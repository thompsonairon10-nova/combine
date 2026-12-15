# Nova-Powers autonomy and parallel agents

This is the owner's requested behavior for Sister on the PC. It is a requirements list, not a claim that these capabilities are implemented.

1. **Autonomous main agent.** Given a goal, Sister plans the work, uses her PC tools, checks the actual results, repairs failures, and continues until the goal is complete or she genuinely needs the owner.
2. **Continuous background operation.** Work survives a closed terminal, a model failure, and a PC restart. Sister saves every job and resumes from its last verified step.
3. **Multiple jobs at once.** Sister can work on separate goals concurrently. Each job has its own status, files, logs, progress, and Stop control. A slow or paused job must not block unrelated jobs.
4. **Self-created parallel workers.** For a large job, Sister can create temporary specialist agents, give each a specific task and scope, and run independent tasks concurrently. She chooses a bounded worker count based on the work and available PC resources. Each worker receives the same Nova-Powers tool interface and applicable skills as Sister, including `auto_learn`, `list_skills`, `load_skill`, `harvest_to_skill`, and `evolve_tool`; the assigned scope limits what the worker should do, not what tools are falsely claimed to exist.
5. **Main-agent review.** Sister collects evidence from every worker, verifies its result, integrates the useful work, and decides what to do next. A worker's claim of completion is not proof.
6. **Isolated work.** Workers may read the same project concurrently. Editing workers use separate workspaces or assigned files. Sister coordinates shared browser tabs, devices, build outputs, and other exclusive resources, and resolves conflicts before integration.
7. **Worker recovery and control.** Sister detects stuck or failed workers, can stop or replace them, and keeps independent jobs moving. She reports completion only after the final checks pass.
8. **Human handoff at a real wall.** A login, permission, sensitive approval, or unclear decision pauses the affected action and explains what the owner needs to do. Other safe jobs may continue. After handback, Sister reads the current state before resuming.
9. **Crash-safe memory.** Sister keeps durable records of conversations, goals, decisions, learned facts with their sources, active jobs, worker assignments, completed actions, and verification evidence. A crash or restart must not erase them. Before resuming, she reloads the records, checks the real PC state, and continues from the last verified action.
10. **Memory quality and control.** Sister distinguishes durable facts from guesses and temporary task context; records provenance and timestamps; updates or corrects stale facts; and lets the owner inspect, search, edit, export, and delete memories. Secrets stay in protected PC configuration rather than conversational memory or sync outputs.
11. **Memory across new sessions.** Starting a new terminal or UI chat must not erase Sister's durable knowledge, active goals, or unfinished jobs. She loads a concise, relevant recap and can retrieve the underlying records when needed. Separate chats keep their own conversation history while sharing the same approved long-term memory; she must not confuse one chat's temporary context with another's.

## Acceptance checks

- Start two independent jobs; both make progress, and stopping one leaves the other running.
- Start a large job with parallel workers; show each worker's assigned scope, evidence, and result, then show Sister's verification before final completion.
- Give a worker an unfamiliar topic; verify it can research, create a skill, load that skill, and use its instructions in the delegated task. Confirm the new skill is available to Sister and to a later worker after restart.
- Restart the terminal and then the PC-side service during active work; jobs and messages recover without repeating already completed consequential actions.
- Attempt overlapping edits to one file or control of one browser tab; the second worker waits or uses an isolated workspace rather than overwriting the first.
- Simulate a worker failure and a human-only login; Sister recovers or pauses the affected work while unrelated jobs continue.
- Confirm that credentials remain on the PC and never appear in worker reports, phone messages, logs, or committed files.
- Crash during a tool action and during a memory write; after restart, verify the memory store remains readable, the job state is reconstructed, and an already completed action is not repeated.
- Correct and delete a remembered fact, restart Sister, and verify the correction persists and the deleted fact does not reappear from a summary or worker copy.
- Start a new terminal session and a new UI session, then verify Sister recalls an approved fact and an unfinished goal, can cite their source records, and does not carry over unrelated private chat text as if it were a fact.

The current autoresponder is a basic text-reply component. This document does not mark the full autonomy and parallel-agent system as complete.
