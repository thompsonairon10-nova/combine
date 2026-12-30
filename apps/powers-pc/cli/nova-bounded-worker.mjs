import { Worker, workerData, parentPort, isMainThread } from 'node:worker_threads';
import { pathToFileURL } from 'node:url';

if (!isMainThread && workerData?.novaBounded === true && workerData.entry === import.meta.url) {
  const { file, names, args } = workerData;
  const mod = await import(pathToFileURL(file).href);
  const fn = names.map(name => mod[name]).find(value => typeof value === 'function');
  if (!fn) throw new Error('Registered implementation has no callable export.');
  parentPort.postMessage(await fn(...args));
}

export async function runBounded(file, names, args, signal, limit, label) {
  const cancelled = { ok: false, cancelled: true, error: 'Cancelled.' };
  if (signal?.aborted) return cancelled;
  const worker = new Worker(new URL(import.meta.url), {
    workerData: { novaBounded: true, entry: import.meta.url, file, names, args },
    execArgv: [],
  });
  let timer, stop;
  try {
    return await new Promise((resolve, reject) => {
      stop = () => resolve(cancelled);
      worker.once('message', resolve);
      worker.once('error', reject);
      worker.once('exit', code => reject(new Error(label + ' exited without a result (' + code + ')')));
      timer = setTimeout(() => resolve({ ok: false, timedOut: true, error: label + ' exceeded ' + limit + ' ms.' }), limit);
      signal?.addEventListener('abort', stop, { once: true });
      if (signal?.aborted) stop();
    });
  } finally {
    clearTimeout(timer);
    signal?.removeEventListener('abort', stop);
    await worker.terminate();
  }
}
