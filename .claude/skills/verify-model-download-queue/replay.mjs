// Runs the replay tests against the real ModelDownloader.kt. Usage: node replay.mjs
// Exit 0: every test is as recorded in sync.json. Exit 1: something changed. Exit 2: could not run.
import { spawnSync } from "node:child_process";
import { existsSync, readFileSync, rmSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = resolve(HERE, "../../..");
const CLASS = "com.bbpillow.haku.platform.ModelDownloaderReplayTest";
const REPORT = join(REPO, "androidApp/build/test-results/testDebugUnitTest", `TEST-${CLASS}.xml`);
const { knownBreaks } = JSON.parse(readFileSync(join(HERE, "sync.json"), "utf8"));

rmSync(REPORT, { force: true }); // an old report must never pass for this run
const init = join(HERE, "replay/replay.init.gradle");
const win = process.platform === "win32";
const r = spawnSync(`"${join(REPO, win ? "gradlew.bat" : "gradlew")}"`, ["-I", `"${init}"`, ":androidApp:testDebugUnitTest", "--tests", CLASS, "--rerun", "--console=plain", "-q"], { cwd: REPO, shell: true, encoding: "utf8" });
if (!existsSync(REPORT)) {
  console.error((r.stdout + r.stderr).slice(-3000));
  process.exit(2);
}
const cases = [...readFileSync(REPORT, "utf8").matchAll(/<testcase name="([^"]+)"[^>]*?(\/>|>[\s\S]*?<\/testcase>)/g)];
let bad = 0;
for (const [, name, body] of cases) {
  const failure = body.match(/<failure message="([^"]*)"/)?.[1];
  const ok = Boolean(failure) === knownBreaks.includes(name);
  if (!ok) bad++;
  console.log(`${ok ? "expected  " : "UNEXPECTED"} ${name}: ${failure ? "BREAKS  " + failure.slice(0, 160) : "holds"}`);
}
const missing = knownBreaks.filter((k) => !cases.some(([, n]) => n === k));
if (missing.length) console.log("NOT RUN: " + missing.join(", "));
process.exit(bad || missing.length || !cases.length ? 1 : 0);
