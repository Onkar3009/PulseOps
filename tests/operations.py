import http.server, json, os, pathlib, secrets, socket, subprocess, threading, tempfile, time
from urllib import parse, request, error

events=[]
vectors=[]
class Receiver(http.server.BaseHTTPRequestHandler):
    def reply(self):
        body=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        status=200
        answer={}
        if self.path=='/alert':
            events.append(body)
            if len(events)==1:status=503
        elif self.path.endswith('/search'):
            assert len(body['vector'])==24
            answer=[dict(id=x) for x in vectors]
        elif '/vectors/' in self.path:
            assert len(body['vector'])==24
            vectors.append(int(self.path.split('/')[-1]))
        else:
            assert body=={'dims':24,'metric':'cosine'}
        self.send_response(status)
        self.end_headers()
        self.wfile.write(json.dumps(answer).encode())
    do_PUT=do_POST=reply
    def log_message(self,*args):pass

sink=http.server.HTTPServer(('127.0.0.1',0),Receiver)
threading.Thread(target=sink.serve_forever,daemon=True).start()
url='http://127.0.0.1:'+str(sink.server_port)
with socket.socket() as sock:
    sock.bind(('127.0.0.1',0))
    port=str(sock.getsockname()[1])
base='http://127.0.0.1:'+port
keys=[secrets.token_hex(18) for _ in range(4)]
def api(cookie='',prefix='',status=200,**fields):
    payload=parse.urlencode(fields).encode() if fields else None
    req=request.Request(base+prefix+'/api',payload,{'Cookie':cookie,'X-Pulse':'1'})
    try:
        with request.urlopen(req,timeout=5) as res:
            assert res.status==status
            if fields.get('action')=='login':return res.headers['Set-Cookie'].split(';')[0]
            return json.load(res)
    except error.HTTPError as ex:
        assert ex.code==status,(ex.code,status)

def until(fn):
    for _ in range(90):
        if fn():return
        time.sleep(.2)
    raise AssertionError('Condition timed out')

with tempfile.TemporaryDirectory() as d:
    env=dict(os.environ,DATA=d,BIND='127.0.0.1',DEMO='true',PORT=port,WORKSPACES='ops',PULSE_KEY=keys[0],
        PULSE_RESPONDER=keys[1],PULSE_VIEWER=keys[2],PULSE_KEY_OPS=keys[3],WEBHOOK_URL=url+'/alert',ESCALATE_SECONDS='2',MINIVEC_URL=url)
    proc=subprocess.Popen(['java','-cp','out','Pulse'],env=env)
    try:
        for _ in range(50):
            try:
                admin=api(action='login',value=keys[0]);break
            except error.URLError:time.sleep(.2)
        responder=api(action='login',value=keys[1])
        viewer=api(action='login',value=keys[2])
        tenant=api(prefix='/w/ops',action='login',value=keys[3])
        api(admin,'/w/ops',401)
        api(tenant,'',401)
        assert api(tenant,'/w/ops')['workspace']=='ops'
        assert api(viewer)['role']=='viewer'
        api(viewer,status=403,action='announce',value='No')
        api(responder,status=403,action='remove',id='none')
        service=api(admin)['ids'].split(',')[0]
        api(admin,action='maintenance',id=service,value=15)
        assert api(admin)[service+'status']=='Maintenance'
        api(admin,action='maintenance',id=service,value=0)
        print('PASS isolated workspaces, RBAC and maintenance')
        with request.urlopen(request.Request(base+'/events',headers={'Cookie':admin}),timeout=8) as stream:
            assert stream.readline().startswith(b':')
            stream.readline()
            api(responder,action='announce',value='Test')
            assert stream.readline().startswith(b'data:')
        assert api(tenant,'/w/ops')['announcement']==''
        print('PASS live event stream and public notice separation')
        api(admin,action='simulate',id=service,value='fail')
        until(lambda:len(events)>=3 and len(vectors)>0)
        assert len({x['eventId'] for x in events})==2 and any(x['event']=='escalated' for x in events)
        incident=api(admin)[service+'active']
        api(responder,action='assign',id=incident,value='On call')
        api(responder,action='ack',id=incident)
        api(admin,action='simulate',id=service,value='normal')
        until(lambda:any(x['event']=='resolved' for x in events))
        print('PASS alert retry, escalation, responder assignment and recovery')
        api(admin,action='simulate',id=service,value='slow')
        until(lambda:len(vectors)>1)
        until(lambda:api(admin).get(api(admin)[service+'active']+'source')=='MiniVec')
        assert api(admin)[api(admin)[service+'active']+'related']==incident
        print('PASS MiniVec contract fixture and historical match')
    finally:
        proc.kill();proc.wait();sink.shutdown()