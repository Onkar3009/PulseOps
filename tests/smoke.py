"""Black-box tests using isolated temporary storage and a local HTTP target."""
import concurrent.futures, http.server, json, os, pathlib, secrets, socket, subprocess, tempfile, threading, time
from urllib import request, parse, error

key=secrets.token_hex(24)
cookie=''
def port():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1',0))
        return sock.getsockname()[1]

base='http://127.0.0.1:'+str(port())
def call(path='/api',expected=200,**fields):
    global cookie
    body=parse.urlencode(fields).encode() if fields else None
    req=request.Request(base+path,body,{'Cookie':cookie,'X-Pulse':'1'})
    try:
        with request.urlopen(req,timeout=5) as r:
            assert r.status==expected
            if r.headers.get('Set-Cookie'):
                cookie=r.headers['Set-Cookie'].split(';')[0]
            return json.load(r)
    except error.HTTPError as ex:
        assert ex.code==expected,(ex.code,expected)
def wait(predicate,seconds=15):
    until=time.monotonic()+seconds
    while time.monotonic()<until:
        try:
            if predicate():return
        except error.URLError:pass
        time.sleep(.25)
    raise AssertionError('Timed out')
def start(d):
    global proc
    proc=subprocess.Popen(['java','-cp','out','Pulse'],env=dict(os.environ,DATA=d,PORT=base.split(':')[-1],BIND='127.0.0.1',PULSE_KEY=key,DEMO='true'))
    wait(lambda:call('/health'))
    call(expected=401)
    call(action='login',value=key)

class Fixture(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(204)
        self.end_headers()

fixture=http.server.HTTPServer(('127.0.0.1',0),Fixture)
threading.Thread(target=fixture.serve_forever,daemon=True).start()
with tempfile.TemporaryDirectory() as d:
    pathlib.Path(d,'targets.properties').write_text('Fixture=http://127.0.0.1:'+str(fixture.server_port)+'/ok')
    try:
        start(d)
        assert 'targets' not in call('/public')
        call(action='add',value='Invalid',target='unknown',interval=10,threshold=500,expected=400)
        call(action='add',value='Fixture',target='Fixture',interval=10,threshold=1000)
        real,web,*_=call()['ids'].split(',')
        wait(lambda:call().get(real+'status')=='Operational')
        assert ':204:' in call()[real+'samples']
        print('PASS authentication, allowlist, live HTTP probe',flush=True)
        call(action='simulate',id=web,value='fail')
        wait(lambda:call().get(web+'status')=='Down')
        incident=call()[web+'active']
        call(action='ack',id=incident)
        def note(i):call(action='note',id=incident,value='Private investigation '+str(i))
        with concurrent.futures.ThreadPoolExecutor(6) as pool:list(pool.map(note,range(12)))
        assert len(call()[incident+'notes'].split(','))==12
        assert 'Private investigation' not in str(call('/public'))
        call(action='announce',value='Investigating')
        assert call('/public')['announcement']=='Investigating'
        print('PASS failure, acknowledgement, concurrent notes, public separation',flush=True)
        proc.kill();proc.wait()
        start(d)
        assert call()[incident+'state']=='Acknowledged'
        call(action='simulate',id=web,value='normal')
        wait(lambda:call()[incident+'state']=='Resolved')
        assert call()['issues']==incident
        call(action='pause',id=web)
        assert call()[web+'status']=='Paused'
        call(action='remove',id=web)
        assert web not in call()['ids']
        call(action='logout');call(expected=401)
        print('PASS restart, recovery, deduplication, pause, removal, logout')
    finally:
        proc.kill();proc.wait()
        fixture.shutdown()
