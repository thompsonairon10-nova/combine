/** Run independent delegated tasks with a fixed upper bound. */
export async function runAgentPool(tasks, worker, { maxWorkers = 3, signal } = {}) {
  if (!Array.isArray(tasks) || tasks.length < 1 || tasks.length > 8)
    throw new Error('Provide between 1 and 8 worker tasks.');
  if (typeof worker !== 'function') throw new Error('Worker runner is required.');
  const limit = Math.min(4, Math.max(1, Math.trunc(Number(maxWorkers) || 3)), tasks.length);
  const results = new Array(tasks.length);
  let next = 0;
  const take = async () => {
    while (next < tasks.length) {
      if (signal?.aborted) throw signal.reason || new Error('Workers cancelled.');
      const index = next++;
      try {
        results[index] = { ok: true, task: tasks[index], result: await worker(tasks[index], index, signal) };
      } catch (error) {
        if (signal?.aborted) throw signal.reason || error;
        results[index] = { ok: false, task: tasks[index], error: String(error?.message || error) };
      }
    }
  };
  await Promise.all(Array.from({ length: limit }, take));
  return results;
}
