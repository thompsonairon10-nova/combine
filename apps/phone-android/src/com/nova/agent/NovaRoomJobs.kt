package com.nova.agent

/**
 * NovaRoomJobs — BUILD 31 §ROOM-JOBBOARD (owner,
 * 2026-12-02 21:17 EST): the group room's JOB BOARD.
 * When a member takes work in the room — a fan-out part,
 * an addressed run, a steering crossing, a DM turn — a
 * job stands here, naming the member and the job, until
 * it settles (done / failed / stopped); then it leaves
 * the board and its outcome stands in the thread (the
 * member's own answer line, or Nova's report of the
 * failure/stop, landed by the absorb roads in NovaChat).
 * One card per live job; simultaneous jobs stand side by
 * side — the board is a live register, not a queue.
 *
 * The board is deliberately thin: a register of live
 * jobs with their outcomes recorded at settle for the
 * caller's report line. It holds no thread and authors
 * no lines. A job whose settle never arrives (a road
 * died without its absorb) is swept at the board's own
 * wall ([WALL_MS]) when the board is read, so a card can
 * never pin forever over a dead job.
 */
object NovaRoomJobs {

    const val WALL_MS: Long = 600_000L

    enum class Outcome { DONE, FAILED, STOPPED }

    data class Job(
        val id: String,
        val member: String,
        val title: String,
        val startedMs: Long,
        val chatId: String = ""
    )

    private val live = LinkedHashMap<String, Job>()
    private val byRun = HashMap<String, MutableList<String>>()
    private var counter = 0L

    /** Bumped whenever the board changes — the sheet's
     *  chrome tick reads it to rebuild an open room. */
    @Volatile
    var version: Long = 0L
        private set

    /** A member takes work: the job stands on the board. */
    @Synchronized
    fun start(member: String, title: String, nowMs: Long, chatId: String = ""): String {
        counter++
        val id = "job-$nowMs-$counter"
        live[id] = Job(id, member, title.trim().take(80), nowMs, chatId)
        version++
        return id
    }

    /** Bind jobs to the parts run that carries them, so
     *  the run's settle settles exactly its own jobs. */
    @Synchronized
    fun bindRun(runId: String, jobIds: List<String>) {
        if (jobIds.isEmpty()) return
        byRun.getOrPut(runId) { ArrayList() }.addAll(jobIds)
    }

    /** Settle one job off the board. Returns the job, or
     *  null when it no longer stands (already settled or
     *  swept) — settling twice is a no-op, never an error. */
    @Synchronized
    fun settle(id: String): Job? {
        val job = live.remove(id) ?: return null
        version++
        return job
    }

    /** The job ids bound to a run (the absorb's settle
     *  list); the binding is consumed by the read. */
    @Synchronized
    fun jobsForRun(runId: String): List<String> =
        byRun.remove(runId) ?: emptyList()

    /** The live board, oldest first. Jobs past the wall
     *  are swept as the board is read. */
    @Synchronized
    fun liveJobs(nowMs: Long): List<Job> {
        val dead = live.values.filter { nowMs - it.startedMs > WALL_MS }.map { it.id }
        if (dead.isNotEmpty()) {
            for (id in dead) live.remove(id)
            version++
        }
        return live.values.toList()
    }

    /** Whether a member currently holds a job on the
     *  board (the DM view's standing read for the
     *  OpenCode member's turn, whose shell carries its
     *  own running flag — the board settles from it). */
    @Synchronized
    fun liveFor(member: String): List<Job> =
        live.values.filter { it.member == member }
}
