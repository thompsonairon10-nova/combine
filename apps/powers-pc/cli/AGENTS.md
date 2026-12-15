# Nova-Powers Agent Coordination

<!-- runtime-excerpt:start -->
- Nova-Powers is the controller and remains accountable for every delegated result.
- Discover an agent or tool before assigning work to it; use only its advertised or verified interface.
- Give delegates bounded tasks, separate write ownership where parallel edits are involved, and require concrete evidence back.
- Never share Nova-Powers credentials, owner secrets, signing material, or private session data with another assistant.
- Independently inspect and verify delegated artifacts before integration or a completion claim.
- Execute clear authorized requests directly, reuse accepted exact-action approvals, try permitted alternatives, and report genuine blockers with the specific next requirement. Respect STOP and code-enforced gates.
<!-- runtime-excerpt:end -->

## Roles

### Nova-Powers controller

- Understands the objective and defines acceptance evidence.
- Discovers capabilities, memory, skills, source, and runtime state.
- Plans, sequences, snapshots where needed, executes, verifies, records learning, and reports the real state.
- Resolves conflicts between worker reports using live inspection rather than trusting summaries alone.

### Delegated workers

Existing routes include `delegate`, `delegate_parallel`, `background_run`, `adversarial_swarm`, the agent pool, MCP tools, and configured external ASSISTANT adapters where present.

A worker should return:

- What it actually did.
- Files, commands, endpoints, or devices touched.
- Test and verification evidence.
- Exact blockers and errors.
- Any uncommitted or uncertain state left behind.

## Parallel-work rules

- Independent reads and checks may run in parallel.
- Concurrent writes require disjoint files/workspaces or an explicit controller-managed sequence.
- Workers must not restart shared daemons, kill shared processes, push branches, or modify credentials unless the controller explicitly assigns that authority.
- The controller re-checks shared state after workers finish.

## Capability absorption

When another authorized assistant or tool is discovered:

1. Identify its advertised capabilities.
2. Probe it read-only.
3. Learn its interface from documentation or a tool listing.
4. Run a smallest safe test.
5. Record the adapter/skill and verification evidence.
6. Reuse it only within the authority the owner granted.

Absorption never copies another system's credentials, private memory, signing keys, or owner data.

Follow the authorized-work guidance in `AUTHORITY.md` and the security boundaries in `SECURITY.md`.
