import { Worker } from 'node:worker_threads';
import { fork } from 'node:child_process';
import { pathToFileURL, fileURLToPath } from 'node:url';

if (process.send && process.argv[1] === fileURLToPath(import.meta.url)) {
  // The owner creates a dedicated POSIX process group. Watch from a second
  // thread so a synchronous generated command cannot block parent-loss cleanup.
  process.once('message', async ({file,names,args,owner}) => {
    if (process.platform !== 'win32' && Number.isSafeInteger(owner) && owner > 1) {
      const monitor = new Worker(`
        const { workerData } = require('node:worker_threads');
        function check() {
          if (process.ppid !== workerData) process.kill(-process.pid,'SIGKILL');
        }
        check();
        setInterval(check,250);
      `, {eval:true,workerData:owner});
      monitor.unref();
      process.once('disconnect',()=>process.kill(-process.pid,'SIGKILL'));
    }
    try {
      const mod = await import(pathToFileURL(file).href);
      const fn = names.map(name => mod[name]).find(value => typeof value === 'function');
      if (!fn) throw Error('Registered implementation has no callable export.');
      process.send({result:await fn(...args)});
    } catch (error) {
      process.send({failure:String(error?.message || error)});
    }
  });
}

export async function runBounded(file,names,args,signal,limit,label) {
  const cancelled = {ok:false,cancelled:true,error:'Cancelled.'};
  if (signal?.aborted) return cancelled;
  // Own a fresh process group so synchronous child commands can be stopped too.
  const grouped = process.platform !== 'win32';
  const child = fork(fileURLToPath(import.meta.url),[],{
    detached:grouped,serialization:'advanced',execArgv:[],stdio:['ignore','ignore','ignore','ipc']
  });
  const closed = new Promise(resolve => child.once('close',resolve));
  let timer,stop;
  try {
    return await new Promise((resolve,reject)=>{
      stop=()=>resolve(cancelled);
      child.once('error',reject);
      child.once('exit',code=>reject(Error(label+' exited without a result ('+code+')')));
      child.once('message',msg=>msg.failure!==undefined ? reject(Error(msg.failure)) : resolve(msg.result));
      timer=setTimeout(()=>resolve({ok:false,timedOut:true,error:label+' exceeded '+limit+' ms.'}),limit);
      signal?.addEventListener('abort',stop,{once:true});
      if(signal?.aborted) return stop();
      child.send({file,names,args,owner:process.pid},err=>{if(err)reject(err)});
    });
  } finally {
    clearTimeout(timer);
    signal?.removeEventListener('abort',stop);
    if(child.pid){
      try {
        if(grouped) process.kill(-child.pid,'SIGKILL');
        else child.kill('SIGKILL');
      } catch(error) {
        if(error.code!=='ESRCH') throw error;
      }
    }
    await closed;
  }
}
