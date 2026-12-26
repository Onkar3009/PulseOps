"""Isolated account flow against a controlled DNS and HTTPS fixture."""
import http.cookiejar, json, os, secrets, socket, subprocess, tempfile, time
from urllib import request, parse, error

def browser():
    return request.build_opener(request.ProxyHandler({}),request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

def call(client,path='/account',expected=200,**fields):
    body=parse.urlencode(fields).encode() if fields else None
    req=request.Request(base+path,body,{'X-Pulse':'1'})
    try:
        with client.open(req,timeout=10) as response:
            assert response.status==expected
            return response.read().decode()
    except error.HTTPError as exc:
        assert exc.code==expected,(path,exc.code,expected)

def launch(entry):
    proc=subprocess.Popen(['java','-cp','out',entry],env=env)
    for _ in range(60):
        try:
            call(browser(),'/health')
            return proc
        except error.URLError:
            time.sleep(.15)
    proc.kill()
    raise AssertionError('Startup failed')

with tempfile.TemporaryDirectory() as data:
    with socket.socket() as sock:
        sock.bind(('127.0.0.1',0))
        port=str(sock.getsockname()[1])
    base='http://127.0.0.1:'+port
    env=dict(os.environ,PORT=port,DATA=data,DEMO='true',WORKSPACES='',BIND='127.0.0.1',PULSE_KEY=secrets.token_hex(20),SECURE_COOKIE='false')
    owner,other,viewer=browser(),browser(),browser()
    login=dict(workspace='alpha',email='a@example.org',password=secrets.token_hex(20))
    api='/w/org_alpha/api'
    proc=launch('PortalFixture')
    try:
        assert 'Team workspaces' in call(owner)
        assert call(owner,action='create',**login)=='/w/org_alpha/'
        call(other,action='create',**dict(login,workspace='beta'))
        call(other,api,401)
        code=call(owner,action='invite',workspace='alpha',role='viewer')
        join=dict(login,action='join',email='b@example.org',code=code)
        call(viewer,**join)
        call(viewer,api,403,action='announce',value='forbidden')
        call(browser(),expected=400,**dict(join,email='c@example.org'))
        time.sleep(1.6)
        code=call(owner,action='invite',workspace='alpha',role='responder',recipient='invitee@example.org')
        person=browser()
        attempt=dict(join,email='invitee@example.org',identity='invitee@example.org',code=code)
        call(person,expected=400,**dict(attempt,email='wrong@example.org',identity='wrong@example.org'))
        time.sleep(1.7)
        call(person,**attempt)
        call(person,api,403,action='add',target='owned.example')
        call(owner,action='revoke',workspace='alpha',email=attempt['email'])
        call(person,api,401)
        call(person,expected=400,**attempt)
        time.sleep(1.7)
        print('PASS recipient binding, role, revocation and replay')
        monitor=dict(action='add',target='https://owned.example/health',value='Store',interval=30,threshold=500)
        call(owner,api,400,**dict(monitor,target='https://unverified.example/health'))
        call(owner,api,**monitor)
        time.sleep(2)
        state=json.loads(call(owner,api))
        assert state[state['ids']+'status']=='Operational',state
        assert 'Store' not in call(other,'/w/org_beta/api')
        public=call(browser(),'/w/org_alpha/public')
        assert 'Store' in public and 'proof' not in public and login['email'] not in public
        call(owner,api,action='add',target='Owned.Example')
        call(owner,api,400,action='add',target='https://owned.example/')
        for bad in ['localhost','127.0.0.1','https://user@owned.example','http://owned.example','owned.example/?secret=1']:
            call(owner,api,400,action='add',target=bad)
        state=json.loads(call(owner,api))
        assert any(state[i]=='owned.example' and str(state[i+'interval'])=='300' for i in state['ids'].split(','))
        time.sleep(4)
        state=json.loads(call(owner,api))
        ids=state['ids'].split(',')
        assert len(ids)==5,ids
        home=next(i for i in ids if state[i]=='owned.example')
        child=next(i for i in ids if state.get(i+'source')==home)
        linked=[i for i in ids if state.get(i+'source')==home]
        assert {state[i+'kind'] for i in linked}=={'Public page','Stylesheet','Image'}
        assert all(state[i+'status']=='Operational' for i in linked)
        assert 'digest' not in call(browser(),'/w/org_alpha/public')
        assert 'published' not in call(browser(),'/w/org_alpha/public')
        assert 'logo.png' not in call(other,'/w/org_beta/api')
        call(owner,api,action='pause',id=home)
        assert json.loads(call(owner,api))[child+'status']=='Paused'
        call(owner,api,action='pause',id=home)
        print('PASS homepage discovery, duplicate suppression, isolation, auto-check and pause')
        call(owner,api,action='logout')
        call(owner,api,401)
    finally:
        proc.kill()
        proc.wait()
    proc=launch('Portal')
    try:
        call(owner,action='login',**login)
        assert 'Store' in call(owner,api)
        assert 'data-portal' in call(owner,'/')
        print('PASS signup, teams, access controls, monitor fixture, public fields, restart and login')
    finally:
        proc.kill()
        proc.wait()
