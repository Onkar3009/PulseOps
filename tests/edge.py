"""Run the packaged browser UI with a test-only script in a temporary copy."""
from pathlib import Path
import tempfile,shutil,os,subprocess,secrets,zipfile,socket,time,urllib.request,json

urllib.request.install_opener(urllib.request.build_opener(urllib.request.ProxyHandler({})))
jar=Path('PulseOps.jar').resolve()
edge=Path(os.environ.get('ProgramFiles(x86)',''))/'Microsoft/Edge/Application/msedge.exe'
assert edge.is_file()
Path('out').mkdir(exist_ok=True)
with tempfile.TemporaryDirectory(dir=Path('out').resolve(),ignore_cleanup_errors=True) as temp:
    root=Path(temp)
    with zipfile.ZipFile(jar) as z:z.extractall(root)
    with socket.socket() as sock:
        sock.bind(('127.0.0.1',0));port=str(sock.getsockname()[1])
    base='http://127.0.0.1:'+port
    key=secrets.token_urlsafe(30)
    # Only the temporary extracted copy contains this ephemeral test invocation.
    with (root/'web/app.js').open('a',encoding='utf8') as f:
        f.write('\n;('+Path('tests/journey.js').read_text(encoding='utf8')+')('+json.dumps(key)+')')
    env=dict(os.environ,PORT=port,BIND='127.0.0.1',PULSE_KEY=key,DATA=str(root/'test-data'),DEMO='true',SECURE_COOKIE='false',WORKSPACES='')
    for k in ['WEBHOOK_URL','MINIVEC_URL','PULSE_RESPONDER','PULSE_VIEWER']:env.pop(k,None)
    subprocess.run(['javac','-cp',str(root),'-d',str(root),'tests/EdgeFixture.java'],check=True)
    page=root/'web/index.html'
    page.write_text(page.read_text(encoding='utf8').replace('</body>','<img src="/hold" hidden></body>'),encoding='utf8')
    server=subprocess.Popen(['java','-cp',str(root),'EdgeFixture'],cwd=root,env=env)
    try:
        for _ in range(60):
            try:
                urllib.request.urlopen(base+'/health',timeout=2).close();break
            except OSError:time.sleep(.2)
        # Use the public notice as a completion signal from the isolated browser.
        proc=subprocess.run([str(edge),'--headless','--no-first-run','--disable-gpu',
            '--dump-dom','--timeout=45000','--user-data-dir='+str(root/'profile'),base+'/'],timeout=90,capture_output=True)
        with urllib.request.urlopen(base+'/public',timeout=5) as response:
            note=json.load(response)['announcement']
        print(note,proc.returncode,flush=True)
        if not note: print(proc.stderr[:350].replace(key.encode(),b'hidden'))
        assert note.startswith('PASS ') and proc.returncode==0 and b'All systems operational' in proc.stdout
    finally:
        server.kill();server.wait()
