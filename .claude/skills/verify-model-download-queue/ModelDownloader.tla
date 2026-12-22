-------------------------- MODULE ModelDownloader --------------------------
(* Model of ModelDownloader.kt (androidApp/.../platform) and DownloadQueue.kt (core/.../network).
   One action = one synchronized(stateLock) block, or one stretch of a job between two points where another
   thread can get in. SKILL.md maps every action to its function. *)
EXTENDS Naturals, Sequences, FiniteSets, TLC

CONSTANTS
  Choices, None,
  MaxJobs,             \* bound: downloads launched in one run
  \* TRUE = the code since the fix of 2026-12-22. FALSE = the code before it.
  ChainHolds,          \* a job always waits for the previous job on its model, even when it is cancelled itself
  DeleteInChain,       \* delete() is itself a job in that chain, on the app scope, not on the screen's
  StartLeavesQueue,    \* startLocked() also removes the model from the queue
  ResumeAtomic         \* resumeIfPartial() re-checks "paused" in the same lock as the start

VARIABLES
  active, job, last, queue, pausedChoices, pausedMark, outFile, part, \* fields and files of ModelDownloader
  jobs,        \* sequence of launched coroutines: [c, kind, pc, cancelled, prev, opened]
  del,         \* the one delete() in flight: [pc, c, job, wasActive, before]
  res,         \* the one resumeIfPartial() in flight: [pc, c]
  userPaused,  \* ghost: the user's last word on this model was "pause" or "delete"
  deletedLive  \* ghost: delete() removed files written by a download started after it
vars == <<active, job, last, queue, pausedChoices, pausedMark, outFile, part, jobs, del, res, userPaused, deletedLive>>

Idle == [pc |-> "idle", c |-> None, job |-> 0, wasActive |-> FALSE, before |-> 0]
NoRes == [pc |-> "idle", c |-> None]

Init ==
  /\ active = None /\ job = 0 /\ last = [c \in Choices |-> 0] /\ queue = <<>>
  /\ pausedChoices = {} /\ pausedMark = {} /\ outFile = {}
  /\ part \in SUBSET Choices \* a .part can be left from an earlier run of the app
  /\ jobs = <<>> /\ del = Idle /\ res = NoRes
  /\ userPaused = {} /\ deletedLive = FALSE

Queued(q) == {q[i] : i \in 1..Len(q)}
Without(q, c) == SelectSeq(q, LAMBDA x : x # c)
Cancel(js, j) == IF j = 0 THEN js ELSE [js EXCEPT ![j].cancelled = TRUE]
Job(k, c, prev) == [c |-> c, kind |-> k, pc |-> "new", cancelled |-> FALSE, prev |-> prev, opened |-> FALSE]
\* every queued model still needs a job id, so the bound never blocks a pop
Room == Len(jobs) + Len(queue) < MaxJobs

\* startLocked(c), given the queue q and job list js at that point
StartLocked(c, q, js) ==
  /\ jobs' = Append(js, Job("download", c, last[c]))
  /\ active' = c /\ job' = Len(js) + 1
  /\ last' = [last EXCEPT ![c] = Len(js) + 1]
  /\ queue' = IF StartLeavesQueue THEN Without(q, c) ELSE q
  /\ pausedMark' = pausedMark \ {c}

\* activeChoice = null; job = null; popAndStartNextLocked()
ClearAndPop(js) ==
  IF queue = <<>>
  THEN active' = None /\ job' = 0 /\ jobs' = js /\ UNCHANGED <<last, queue, pausedMark>>
  ELSE StartLocked(Head(queue), Tail(queue), js)

\* body of start(c)
Start(c) ==
  /\ Room
  /\ IF job # 0 /\ active = c THEN UNCHANGED <<active, job, last, queue, jobs, pausedMark>>
     ELSE IF job # 0
     THEN /\ queue' = IF c \in Queued(queue) THEN queue ELSE Append(queue, c)
          /\ UNCHANGED <<active, job, last, jobs, pausedMark>>
     ELSE StartLocked(c, queue, jobs)
  /\ pausedChoices' = pausedChoices \ {c}

-----------------------------------------------------------------------------
(* What the user and the system do *)

UserStart(c) ==
  /\ Start(c) /\ userPaused' = userPaused \ {c}
  /\ UNCHANGED <<outFile, part, del, res, deletedLive>>

UserPause ==
  /\ active # None
  /\ userPaused' = userPaused \cup {active}
  /\ pausedChoices' = (pausedChoices \cup {active}) \ (IF queue = <<>> THEN {} ELSE {Head(queue)})
  /\ LET marked == pausedMark \cup {active}
         js == Cancel(jobs, job)
     IN IF queue = <<>>
        THEN active' = None /\ job' = 0 /\ jobs' = js /\ pausedMark' = marked /\ UNCHANGED <<last, queue>>
        ELSE LET n == Head(queue) IN
             /\ jobs' = Append(js, Job("download", n, last[n]))
             /\ active' = n /\ job' = Len(js) + 1 /\ last' = [last EXCEPT ![n] = Len(js) + 1]
             /\ queue' = IF StartLeavesQueue THEN Without(Tail(queue), n) ELSE Tail(queue)
             /\ pausedMark' = marked \ {n}
  /\ UNCHANGED <<outFile, part, del, res, deletedLive>>

\* pauseAll(), from the foreground-service timeout
PauseAll ==
  /\ active # None \/ queue # <<>>
  /\ queue' = <<>> /\ active' = None /\ job' = 0 /\ jobs' = Cancel(jobs, job)
  /\ pausedChoices' = IF active = None THEN pausedChoices ELSE pausedChoices \cup {active}
  /\ UNCHANGED <<last, pausedMark, outFile, part, del, res, userPaused, deletedLive>>

CancelQueued(c) ==
  /\ c \in Queued(queue) /\ queue' = Without(queue, c)
  /\ UNCHANGED <<active, job, last, pausedChoices, pausedMark, outFile, part, jobs, del, res, userPaused, deletedLive>>

-----------------------------------------------------------------------------
(* delete(c): lock, then cancel, join, delete files, then lock and pop *)

DeleteBegin(c) ==
  /\ ~DeleteInChain /\ del.pc = "idle"
  /\ pausedChoices' = pausedChoices \ {c} /\ userPaused' = userPaused \cup {c}
  /\ queue' = Without(queue, c)
  /\ IF active = c
     THEN /\ del' = [pc |-> "cancel", c |-> c, job |-> job, wasActive |-> TRUE, before |-> Len(jobs)]
          /\ active' = None /\ job' = 0
     ELSE /\ del' = [pc |-> "cancel", c |-> c, job |-> last[c], wasActive |-> FALSE, before |-> Len(jobs)]
          /\ UNCHANGED <<active, job>>
  /\ UNCHANGED <<last, pausedMark, outFile, part, jobs, res, deletedLive>>

DeleteCancel ==
  /\ del.pc = "cancel"
  /\ jobs' = Cancel(jobs, del.job) /\ del' = [del EXCEPT !.pc = "join"]
  /\ UNCHANGED <<active, job, last, queue, pausedChoices, pausedMark, outFile, part, res, userPaused, deletedLive>>

Ended(j) == IF j = 0 THEN TRUE ELSE jobs[j].pc = "done"
NewerWrote(c, i) == \E j \in (i + 1)..Len(jobs) : jobs[j].c = c /\ jobs[j].opened

DeleteFiles ==
  /\ del.pc = "join" /\ Ended(del.job)
  /\ deletedLive' = (deletedLive \/ NewerWrote(del.c, del.before))
  /\ outFile' = outFile \ {del.c} /\ part' = part \ {del.c} /\ pausedMark' = pausedMark \ {del.c}
  /\ del' = [del EXCEPT !.pc = "pop"]
  /\ UNCHANGED <<active, job, last, queue, pausedChoices, jobs, res, userPaused>>

DeletePop ==
  /\ del.pc = "pop" /\ del' = Idle
  /\ IF del.wasActive /\ active = None /\ job = 0
     THEN /\ ClearAndPop(jobs)
          /\ pausedChoices' = IF queue = <<>> THEN pausedChoices ELSE pausedChoices \ {Head(queue)}
     ELSE UNCHANGED <<active, job, last, queue, jobs, pausedMark, pausedChoices>>
  /\ UNCHANGED <<outFile, part, res, userPaused, deletedLive>>

\* the coroutine that called delete() is cancelled at a suspension point (its screen closed)
DeleteScreenCloses ==
  /\ del.pc \in {"join", "pop"} /\ del' = Idle
  /\ UNCHANGED <<active, job, last, queue, pausedChoices, pausedMark, outFile, part, jobs, res, userPaused, deletedLive>>

\* delete() as it is now: one lock that cancels the download and appends the deletion to the model's chain
ChainedDelete(c) ==
  /\ DeleteInChain /\ Room
  /\ pausedChoices' = pausedChoices \ {c} /\ userPaused' = userPaused \cup {c}
  /\ queue' = Without(queue, c)
  /\ jobs' = Append(IF active = c THEN Cancel(jobs, job) ELSE jobs, [Job("delete", c, last[c]) EXCEPT !.pc = "wait"])
  /\ last' = [last EXCEPT ![c] = Len(jobs) + 1]
  /\ IF active = c THEN active' = None /\ job' = 0 ELSE UNCHANGED <<active, job>>
  /\ UNCHANGED <<pausedMark, outFile, part, del, res, deletedLive>>

ChainedDeleteFiles(j) ==
  /\ j <= Len(jobs) /\ jobs[j].kind = "delete" /\ jobs[j].pc = "wait" /\ ~jobs[j].cancelled /\ Ended(jobs[j].prev)
  /\ jobs' = [jobs EXCEPT ![j].pc = "finally"]
  /\ outFile' = outFile \ {jobs[j].c} /\ part' = part \ {jobs[j].c} /\ pausedMark' = pausedMark \ {jobs[j].c}
  /\ deletedLive' = (deletedLive \/ NewerWrote(jobs[j].c, j))
  /\ UNCHANGED <<active, job, last, queue, pausedChoices, del, res, userPaused>>

-----------------------------------------------------------------------------
(* resumeIfPartial(c): lock and check, launch, check again, then start() *)

ResumeBegin(c) ==
  /\ res.pc = "idle" /\ c \notin pausedChoices /\ ~(job # 0 /\ active = c)
  /\ res' = [pc |-> "recheck", c |-> c]
  /\ UNCHANGED <<active, job, last, queue, pausedChoices, pausedMark, outFile, part, jobs, del, userPaused, deletedLive>>

ResumeSkips == res.c \in pausedChoices \cup pausedMark \cup outFile \/ res.c \notin part
\* the re-check also sees a job, such as a delete, still at work on the model
ResumeSkipsNow == ResumeSkips \/ last[res.c] # 0

ResumeRecheck ==
  /\ res.pc = "recheck" /\ res' = IF ResumeSkips THEN NoRes ELSE [res EXCEPT !.pc = "start"]
  /\ UNCHANGED <<active, job, last, queue, pausedChoices, pausedMark, outFile, part, jobs, del, userPaused, deletedLive>>

ResumeStart ==
  /\ res.pc = "start" /\ res' = NoRes
  /\ IF ResumeAtomic /\ ResumeSkipsNow
     THEN UNCHANGED <<active, job, last, queue, jobs, pausedMark, pausedChoices>>
     ELSE Start(res.c)
  /\ UNCHANGED <<outFile, part, del, userPaused, deletedLive>>

-----------------------------------------------------------------------------
(* One launched coroutine j *)

JobStep(j, pc) == jobs' = [jobs EXCEPT ![j].pc = pc]
OnlyJobs == UNCHANGED <<active, job, last, queue, pausedChoices, pausedMark, del, res, userPaused, deletedLive>>

\* cancelled before it was dispatched: the body, and its finally, never run
JobDispatch(j) ==
  /\ j <= Len(jobs) /\ jobs[j].pc = "new" /\ OnlyJobs /\ UNCHANGED <<outFile, part>>
  /\ IF ChainHolds THEN JobStep(j, "wait")
     ELSE IF jobs[j].cancelled THEN JobStep(j, "done")
     ELSE jobs' = [Cancel(jobs, jobs[j].prev) EXCEPT ![j].pc = "wait"]

\* previousSameChoice?.cancelAndJoin(): join() itself throws when j is cancelled
JobWaitOver(j) ==
  /\ j <= Len(jobs) /\ jobs[j].pc = "wait" /\ OnlyJobs /\ UNCHANGED <<outFile, part>>
  /\ \/ /\ ~ChainHolds /\ jobs[j].cancelled /\ jobs[j].prev # 0
        /\ JobStep(j, "finally")
     \/ /\ jobs[j].kind = "download" /\ Ended(jobs[j].prev)
        /\ (~ChainHolds /\ jobs[j].cancelled) => jobs[j].prev = 0
        /\ JobStep(j, IF ChainHolds /\ jobs[j].cancelled THEN "finally" ELSE "connect")

\* download(): file already there, or the connection fails
JobStopsEarly(j) ==
  /\ j <= Len(jobs) /\ jobs[j].pc = "connect" /\ JobStep(j, "finally") /\ OnlyJobs /\ UNCHANGED <<outFile, part>>

\* write(): opens the .part. No cancellation check before this
JobOpensPart(j) ==
  /\ j <= Len(jobs) /\ jobs[j].pc = "connect" /\ jobs[j].c \notin outFile
  /\ jobs' = [jobs EXCEPT ![j].pc = "write", ![j].opened = TRUE] /\ part' = part \cup {jobs[j].c} /\ OnlyJobs /\ UNCHANGED outFile

\* cancelled or failed, once the blocking read returns
JobStopsWriting(j) ==
  /\ j <= Len(jobs) /\ jobs[j].pc = "write" /\ JobStep(j, "finally") /\ OnlyJobs /\ UNCHANGED <<outFile, part>>

JobCompletes(j) ==
  /\ j <= Len(jobs) /\ jobs[j].pc = "write" /\ JobStep(j, "finally") /\ outFile' = outFile \cup {jobs[j].c} /\ part' = part \ {jobs[j].c} /\ OnlyJobs

\* onJobFinished()
JobFinished(j) ==
  /\ j <= Len(jobs) /\ jobs[j].pc = "finally"
  /\ LET js == [jobs EXCEPT ![j].pc = "done"]
         freed == IF last[jobs[j].c] = j THEN [last EXCEPT ![jobs[j].c] = 0] ELSE last
     IN IF ~(job = j \/ (jobs[j].kind = "delete" /\ job = 0)) THEN jobs' = js /\ last' = freed /\ UNCHANGED <<active, job, queue, pausedMark, pausedChoices>>
        ELSE IF queue = <<>>
        THEN active' = None /\ job' = 0 /\ jobs' = js /\ last' = freed /\ UNCHANGED <<queue, pausedMark, pausedChoices>>
        ELSE LET n == Head(queue) IN
             /\ jobs' = Append(js, Job("download", n, freed[n]))
             /\ active' = n /\ job' = Len(js) + 1 /\ last' = [freed EXCEPT ![n] = Len(js) + 1]
             /\ queue' = IF StartLeavesQueue THEN Without(Tail(queue), n) ELSE Tail(queue)
             /\ pausedMark' = pausedMark \ {n} /\ pausedChoices' = pausedChoices \ {n}
  /\ UNCHANGED <<outFile, part, del, res, userPaused, deletedLive>>

Next ==
  \/ \E c \in Choices : UserStart(c) \/ CancelQueued(c) \/ DeleteBegin(c) \/ ChainedDelete(c) \/ ResumeBegin(c)
  \/ UserPause \/ PauseAll
  \/ DeleteCancel \/ DeleteFiles \/ DeletePop \/ DeleteScreenCloses
  \/ ResumeRecheck \/ ResumeStart
  \/ \E j \in 1..MaxJobs : \/ JobDispatch(j) \/ JobWaitOver(j) \/ JobStopsEarly(j) \/ JobOpensPart(j)
                             \/ JobStopsWriting(j) \/ JobCompletes(j) \/ JobFinished(j)
                             \/ ChainedDeleteFiles(j)

Spec == Init /\ [][Next]_vars

\* the two models are interchangeable
Sym == Permutations(Choices)

-----------------------------------------------------------------------------
(* The promises *)

\* Two downloads never write the same .part at once.
OneWriterPerFile ==
  \A i, j \in 1..Len(jobs) : (i # j /\ jobs[i].pc = "write" /\ jobs[j].pc = "write") => jobs[i].c # jobs[j].c

\* delete() never removes what was downloaded by a start that came after it.
DeleteSparesNewDownload == ~deletedLive

\* Waiting models always have a running download, or a delete in progress, that will start them.
QueueNeverStuck == (queue # <<>> /\ job = 0) =>
  \/ del.pc # "idle"
  \/ \E j \in 1..Len(jobs) : jobs[j].kind = "delete" /\ jobs[j].pc # "done"

\* A model the user paused or deleted does not download until the user starts it.
StoppedStaysStopped == active \notin userPaused
=============================================================================
