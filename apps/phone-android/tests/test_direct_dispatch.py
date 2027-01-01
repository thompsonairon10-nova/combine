from pathlib import Path
import os, tempfile, subprocess, json
def test_direct_dispatch():
 d=Path(__file__).resolve().parents[1]/'src/com/nova/agent'
 src=(d/'NovaChatDoors.kt').read_text()
 part=src[src.index('            val adbBin =',src.index('// FULL ADB DOOR')):src.index('            val adbLabel =',src.index('// FULL ADB DOOR'))]
 quote=next(x for x in (d/'NovaLinux.kt').read_text().splitlines() if 'fun shellQuote(value:' in x)
 text='object NovaLinuxCore { '+quote+' }\nobject NovaAdbUi { fun selectPhone(a:Boolean,b:Boolean)="target=127.0.0.1:5555" }\nfun main(args:Array<String>){val adbArgs=args[0].replace("@@",0.toChar().toString())\n'+part+'\nprint(linuxCmd)}'
 with tempfile.TemporaryDirectory() as tmp:
  f=Path(tmp,'Direct.kt');f.write_text(text)
  subprocess.run(['kotlinc',str(f),'-nowarn','-include-runtime','-d',tmp+'/direct.jar'],check=True)
  bin=Path(tmp,'bin');bin.mkdir()
  exe=bin/'adb';exe.write_text('#!/usr/bin/env python3\nimport json,sys\nprint(json.dumps(sys.argv[1:]))\n');exe.chmod(0o700)
  target=['-s','127.0.0.1:5555']
  remote="echo 'hi there' | cat"
  for cmd,want in [('shell@@'+remote,target+['shell',remote]),('get-state',target+['get-state']),('exec-out screencap -p',target+['exec-out','screencap','-p']),('-s test shell@@id',['-s','test','shell','id']),('devices -l',['devices','-l']),('connect localhost:1234',['connect','localhost:1234'])]:
   script=subprocess.check_output(['java','-jar',tmp+'/direct.jar',cmd],text=True)
   result=subprocess.check_output(['sh','-c',script],env=dict(os.environ,APK_TOOLS_HOME=tmp),text=True)
   assert json.loads(result)==want
  print('direct dispatch 6/6')

if __name__ == "__main__":
    test_direct_dispatch()
