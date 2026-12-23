"""Run against a disposable DEMO=true instance with a real MiniVec service."""
import os, time, json, http.cookiejar, urllib.request, urllib.parse
client=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
def api(**fields):
    body=urllib.parse.urlencode(fields).encode() if fields else None
    req=urllib.request.Request("http://127.0.0.1:8091/api",body,{"X-Pulse":"1"})
    with client.open(req,timeout=8) as response:return json.load(response)
def wait(condition):
    for _ in range(100):
        state=api()
        if condition(state):return state
        time.sleep(1)
    raise RuntimeError("Expected incident or vector index change was not observed")
api(action="login",value=os.environ["PULSE_KEY"])
state=api()
monitor=next(m for m in state["ids"].split(",") if state[m+"target"]=="demo:checkout")
assert not state.get(monitor+"active")
previous=None
try:
    for _ in range(2):
        api(action="simulate",id=monitor,value="fail")
        incident=wait(lambda s:s.get(monitor+"active"))[monitor+"active"]
        state=wait(lambda s:s.get(incident+"indexed")=="yes")
        if previous:
            assert state[incident+"source"]=="MiniVec"
            assert state[incident+"related"]==previous
        previous=incident
        api(action="simulate",id=monitor,value="normal")
        wait(lambda s:s[incident+"state"]=="Resolved")
    print("PASS live MiniVec retrieval")
finally:
    api(action="simulate",id=monitor,value="normal")
    api(action="logout")
