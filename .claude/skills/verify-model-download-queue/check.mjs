// Model-checks ModelDownloader.tla. Usage: node check.mjs [--trace] [--hashes] [--out DIR]
// Exit 0: every result is as expected. Exit 1: something changed, read the output. Exit 2: could not run.
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, renameSync, rmSync, writeFileSync } from "node:fs";
import { homedir, tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = resolve(HERE, "../../..");
const TLC_URL = "https://github.com/tlaplus/tlaplus/releases/download/v1.7.4/tla2tools.jar";
const TLC_SHA256 = "936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88";
const { code: CODE, covers } = JSON.parse(readFileSync(join(HERE, "sync.json"), "utf8"));

// promise -> the flag whose fix it needs
const NEEDS = {
  OneWriterPerFile: "ChainHolds",
  DeleteSparesNewDownload: "DeleteInChain",
  QueueNeverStuck: "DeleteInChain",
  StoppedStaysStopped: "ResumeAtomic",
};
const PROMISES = Object.keys(NEEDS);
const FIXED = Object.fromEntries(Object.keys(CODE).map((k) => [k, true]));
const args = process.argv.slice(2);
// fewest jobs that show every break; once delete() is a job of its own the fixed variants need one more
const maxJobs = (flags) => (flags.DeleteInChain ? 4 : 3);
const outArg = args.includes("--out") ? resolve(args[args.indexOf("--out") + 1]) : null;
let work = outArg;

async function tlcJar() {
  const jar = join(homedir(), ".cache", "tla", "tla2tools-1.7.4.jar");
  const ok = (b) => createHash("sha256").update(b).digest("hex") === TLC_SHA256;
  if (existsSync(jar) && ok(readFileSync(jar))) return jar;
  const body = Buffer.from(await (await fetch(TLC_URL)).arrayBuffer());
  if (!ok(body)) throw new Error("tla2tools.jar checksum mismatch");
  mkdirSync(dirname(jar), { recursive: true });
  writeFileSync(jar + ".tmp", body);
  renameSync(jar + ".tmp", jar);
  return jar;
}

function run(jar, name, flags, invariants) {
  const dir = join(work, name);
  mkdirSync(dir, { recursive: true });
  copyFileSync(join(HERE, "ModelDownloader.tla"), join(dir, "ModelDownloader.tla"));
  const constants = Object.entries(flags).map(([k, v]) => `  ${k} = ${v ? "TRUE" : "FALSE"}`).join("\n");
  writeFileSync(
    join(dir, "ModelDownloader.cfg"),
    `CONSTANTS\n  Choices = {A, B}\n  None = None\n  MaxJobs = ${maxJobs(flags)}\n${constants}\nSPECIFICATION Spec\nSYMMETRY Sym\nINVARIANTS ${invariants.join(" ")}\nCHECK_DEADLOCK FALSE\n`,
  );
  return new Promise((done, fail) => {
    // own tmpdir: TLC unpacks its standard modules there, and parallel runs would overwrite each other's
    const p = spawn("java", ["-XX:+UseParallelGC", "-Xmx2g", `-Djava.io.tmpdir=${dir}`, "-cp", jar, "tlc2.TLC", "-workers", ["code", "fixed-all"].includes(name) ? "6" : "2", "-metadir", join(dir, "states"), "ModelDownloader"], { cwd: dir });
    let text = "";
    p.stdout.on("data", (d) => (text += d));
    p.stderr.on("data", (d) => (text += d));
    p.on("error", fail);
    p.on("close", (status) => {
      writeFileSync(join(dir, "tlc.out"), text);
      if (status !== 0 && status !== 12) return fail(new Error(`${name}: TLC exit ${status}\n${text.slice(-2000)}`));
      done({ name, broken: text.match(/Invariant (\w+) is violated/)?.[1] ?? null, text, states: text.match(/(\d+) distinct states found/g)?.at(-1) });
    });
  });
}

const steps = (text) => [...text.matchAll(/^State \d+: <(\w+(?:\([^)]*\))?)/gm)].map((m) => m[1]);

async function main() {
  const hash = (f) => createHash("sha256").update(readFileSync(join(REPO, f), "utf8").replaceAll("\r\n", "\n")).digest("hex");
  const stale = Object.entries(covers).filter(([f, h]) => !existsSync(join(REPO, f)) || hash(f) !== h).map(([f]) => f);
  if (args.includes("--hashes")) return console.log(JSON.stringify(Object.fromEntries(Object.keys(covers).map((f) => [f, hash(f)])), null, 2));
  const jar = await tlcJar();
  work ??= mkdtempSync(join(tmpdir(), "haku-tla-"));
  const jobs = [
    // the code as it is: one run when every fix is in, else one per promise, because TLC stops at the first break
    ...(Object.values(CODE).every(Boolean)
      ? [{ name: "code", flags: CODE, inv: PROMISES, want: null }]
      : [...PROMISES.map((p) => ({ name: `code-${p}`, flags: CODE, inv: [p], want: CODE[NEEDS[p]] ? null : p })),
         { name: "fixed-all", flags: FIXED, inv: PROMISES, want: null }]),
    // each promise must fail when only its own fix is missing
    ...PROMISES.map((p) => ({ name: `without-${NEEDS[p]}-${p}`, flags: { ...FIXED, [NEEDS[p]]: false }, inv: [p], want: p })),
    { name: "without-StartLeavesQueue", flags: { ...FIXED, StartLeavesQueue: false }, inv: ["StoppedStaysStopped"], want: "StoppedStaysStopped" },
  ];
  const results = [];
  const pending = [...jobs];
  await Promise.all([1, 2, 3].map(async () => {
    for (let j; (j = pending.shift()); ) results.push({ ...j, ...(await run(jar, j.name, j.flags, j.inv)) });
  }));
  let bad = 0;
  for (const j of jobs) {
    const r = results.find((x) => x.name === j.name);
    const ok = r.broken === j.want;
    if (!ok) bad++;
    console.log(`${ok ? "expected  " : "UNEXPECTED"} ${j.name}: ${r.broken ? "BREAKS" : "holds"} (${r.states})`);
    if (r.broken && (!ok || (args.includes("--trace") && j.name.startsWith("code-")))) console.log("    " + steps(r.text).join("\n    "));
  }
  if (stale.length) console.log(`\nSTALE: the code changed since the model was last matched to it:\n  ${stale.join("\n  ")}\nFollow "When the code changed" in SKILL.md.`);
  if (outArg) console.log(`\nConfigs and TLC output: ${work}`);
  else rmSync(work, { recursive: true, force: true });
  process.exitCode = bad || stale.length ? 1 : 0;
}
main().catch((e) => { console.error(e.message); process.exitCode = 2; });
