import secrets, os, pathlib, tempfile, subprocess, socket, time, urllib.request
jar=pathlib.Path('PulseOps.jar').resolve()
with tempfile.TemporaryDirectory() as root:
    with socket.socket() as sock:
        sock.bind(('127.0.0.1',0))
        port=str(sock.getsockname()[1])
    server=subprocess.Popen(['java','-jar',str(jar)],cwd=root,
        env=dict(os.environ,BIND='127.0.0.1',PORT=port,DATA=root,PULSE_KEY=secrets.token_urlsafe(32)))
    try:
        url='http://127.0.0.1:'+port
        for _ in range(40):
            try:
                urllib.request.urlopen(url+'/health').close()
                break
            except OSError:time.sleep(.25)
        for path in ['/','/status','/style.css','/app.js','/icon.svg','/manifest.webmanifest','/public']:
            with urllib.request.urlopen(url+path) as res:
                assert res.status==200 and len(res.read())>50
        print('PASS standalone JAR from a clean directory')
    finally:
        server.kill()
        server.wait()
