'use strict'
const root=document.querySelector('#root'),modal=document.querySelector('dialog'),toast=document.querySelector('#toast')
const pub=location.pathname.endsWith('/status')
let stream
const admin=()=>!s.role||s.role==='admin', edit=()=>s.role!=='viewer'
let s={},ids=[],issues=[],page='Overview',selected='',timer,connected=false,previous=null,revision=0
const esc=x=>String(x??'').replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;')
const list=k=>s[k]?s[k].split(','):[]
const samples=id=>list(id+'samples').map(x=>x.split(':').map(Number))
const date=t=>new Date(+t).toLocaleString()
const pct=(a,p)=>a.length?[...a].sort((a,b)=>a-b)[Math.ceil(a.length*p)-1]+' ms':'—'
const ratio=a=>a.length?(100*a.filter(r=>!r[3]).length/a.length).toFixed(2)+'%':'—'
const logo='<div class="logo"><img src="/icon.svg" alt="">PulseOps</div>'
const tag=t=>'<span class="tag '+esc(t)+'">'+esc(t)+'</span>'
const btn=(label,doit,id='',cl='')=>'<button class="'+cl+'" data-do="'+doit+'" data-id="'+esc(id)+'">'+label+'</button>'
const sim=id=>s[id+'sim']==='true'?'<span class="sim">DEMO</span>':''
function message(t){toast.textContent=t;toast.hidden=false;clearTimeout(timer);timer=setTimeout(()=>toast.hidden=true,5000)}
function bars(id){
 const a=samples(id).slice(0,36).reverse()
 return '<div class="bars">'+'<b></b>'.repeat(36-a.length)+a.map(r=>'<b class="'+(r[3]?'bad':'up')+'" title="'+date(r[0])+' · '+r[1]+' ms · HTTP '+r[2]+'"></b>').join('')+'</div>'
}
function chart(group){
 const rows=group.map(id=>samples(id).slice(0,60).reverse())
 const max=Math.max(100,...rows.flat().map(r=>r[1]))
 const colors=['#ac92ff','#51d8b5','#ffa967','#78b5ff','#e68ac3','#e4db82']
 const lines=rows.map((a,i)=>{
  const points=a.map((r,j)=>[(60-a.length+j)*996/59+2,176-r[1]*165/max])
  if(!a.length)return ''
  const [x,y]=points.at(-1),c=colors[i%6]
  return '<polyline vector-effect="non-scaling-stroke" fill="none" stroke="'+c+'" stroke-width="2" points="'+points.join(' ')+'"/><circle cx="'+x+'" cy="'+y+'" r="3" fill="'+c+'"/>'
 }).join('')
 return '<section class="card"><div class="row"><h2>Response time</h2><p>Scale 0 – '+max+' ms</p></div><svg class="chart" viewBox="0 0 1000 180" preserveAspectRatio="none" aria-label="Recent response times">'+[11,52,94,135,176].map(y=>'<path stroke="#323441" stroke-dasharray="4 5" d="M0 '+y+'H1000"/>').join('')+lines+'</svg><div class="row"><div class="actions">'+group.map((id,i)=>'<span style="color:'+colors[i%6]+'">● '+esc(s[id])+'</span>').join('')+'</div><p>Last 60 checks per service</p></div></section>'
}
function discovery(id){
 if(pub||!s.managed)return ''
 const lines=[]
 if(s[id+'source'])lines.push((s[id+'kind']||'Published service')+' from '+s[s[id+'source']])
 if(s[id+'analyzed'])lines.push(s[id+'changed']?'Text last changed '+date(s[id+'changed']):'Tracking homepage text')
 if(s[id+'dnsMs']!==undefined)lines.push('DNS lookup '+s[id+'dnsMs']+' ms')
 if(s[id+'discovery'])lines.push(s[id+'discovery'])
 if(s[id+'transport'])lines.push(s[id+'transport'])
 const expiry=Number(s[id+'expires'])
 if(expiry)lines.push('Certificate expires '+new Date(expiry).toLocaleDateString()+(expiry-Date.now()<14*86400000?' (renew soon)':''))
 return lines.map(line=>'<div style="font-size:12px;opacity:.8;white-space:normal">'+esc(line)+'</div>').join('')
}
function table(){
 return '<section class="card"><div class="row"><h2>Service health</h2><p>Last 36 checks · newest on right</p></div><div class="table"><table><thead><tr><th>Service</th><th>Status</th><th>History</th><th>Last latency</th><th>Pass rate</th></tr></thead><tbody>'+ids.map(id=>{
  const rows=samples(id)
  return '<tr><td>'+(pub?esc(s[id]):btn(esc(s[id]),'detail',id,'link'))+sim(id)+discovery(id)+'</td><td>'+tag(s[id+'status'])+'</td><td>'+bars(id)+'</td><td>'+(rows.length?rows[0][1]+' ms':'—')+'</td><td>'+ratio(rows)+'</td></tr>'
 }).join('')+'</tbody></table></div>'+(!ids.length?'<p class="empty">'+(s.managed==='true'&&admin()?'Choose Monitor website and paste your homepage to start automatic checks.':'No monitors configured.')+'</p>':'')+'</section>'
}
const logs=k=>list(k).map(v=>'<div class="line"><time>'+date(v.split(' ')[0])+'</time>'+esc(v.slice(v.indexOf(' ')+1))+'</div>').join('')
function operations(){
 const nodes=ids.map(id=>'<article class="node">'+tag(s[id+'status'])+'<h2>'+btn(esc(s[id]),'detail',id,'link')+sim(id)+'</h2><p>Upstream · '+esc(s[s[id+'parent']]||'None')+'</p><div class="line">'+bars(id)+'</div></article>').join('')
 return '<section class="card"><h2>Service dependencies</h2><div class="nodes">'+nodes+'</div></section><section class="card"><h2>Webhook delivery</h2><p>'+esc(s.alerts)+' · '+list('pending').length+' queued · '+list('failed').length+' exhausted</p>'+list('failed').map(k=>'<div class="line row">'+esc(k)+(admin()?btn('Retry','retry',k):'')+'</div>').join('')+'</section>'
}
function insights(id){
 const r=s[id+'related']
 return '<p>Owner · '+esc(s[id+'owner']||'Unassigned')+(s[id+'escalated']?' · Escalated':'')+'</p>'+
 (r?'<div class="banner">Similar resolved incident · '+esc(s[r])+' · '+esc(s[r+'cause'])+' · '+esc(s[id+'source'])+'<p>'+esc(list(r+'notes')[0]?.split(' ').slice(1).join(' ')||'No notes saved')+'</p></div>':'')
}
function incidents(){
 return issues.map(id=>{
  let st=s[id+'state'],m=ids.find(m=>s[m+'active']===id),parent=s[m+'parent']
  let elapsed=Math.floor(((+s[id+'end']||Date.now())-s[id+'start'])/1000)
  return '<section class="card"><div class="row"><h2>'+esc(s[id])+' · '+esc(s[id+'cause'])+'</h2>'+tag(st)+'</div><p>'+date(s[id+'start'])+' · '+elapsed+' seconds · '+id+'</p>'+
   (parent&&s[parent+'active']?'<div class="banner">Related upstream incident · '+esc(s[parent])+' · Investigate this dependency first.</div>':'')+
   insights(id)+'<div class="line actions">'+(edit()?btn('Assign','assign',id):'')+(edit()&&st==='Open'?btn('Acknowledge','ack',id,'primary'):'')+(edit()?btn('Add note','note',id):'')+btn('Export report','export',id)+'</div>'+logs(id+'notes')+'</section>'
 }).join('')||'<div class="card empty">No incidents recorded. Two consecutive violations open an incident.</div>'
}
function detail(id){
 const a=samples(id),values=a.map(r=>r[1])
 return '<section class="card"><div class="row">'+tag(s[id+'status'])+(admin()?btn(s[id+'paused']==='yes'?'Resume':'Pause','pause',id)+btn('Maintenance','maintenance',id):'')+'</div><p>'+esc(s[id+'reason']||'Awaiting check')+' · Every '+s[id+'interval']+'s · Budget '+s[id+'threshold']+' ms</p><p>Upstream dependency · '+esc(s[s[id+'parent']]||'None')+'</p>'+
 (admin()&&sim(id)?'<div class="line actions">'+btn('Simulate outage','fail',id)+btn('Add latency','slow',id)+btn('Restore','normal',id,'primary')+' Mode · '+esc(s[id+'mode']||'normal')+'</div>':'')+'</section>'+
 '<div class="card"><h2>Latency anomaly score</h2><p>'+(+s[id+'score']?s[id+'score']+' / 100 · 48 isolation trees · score is not a probability':'Learning from the first 16 passing checks')+'</p></div>'+chart([id])+'<section class="card"><div class="row"><h2>Check history</h2><p>P50 '+pct(values,.5)+' · P95 '+pct(values,.95)+' · P99 '+pct(values,.99)+'</p></div>'+a.slice(0,15).map(r=>'<div class="line row"><time>'+date(r[0])+'</time>'+tag(r[3]?'Degraded':'Operational')+'<span>'+(r[2]?'HTTP '+r[2]:'No response')+' · '+r[1]+' ms</span></div>').join('')+'</section>'+(admin()?btn('Remove monitor','remove',id):'')
}
function render(){
 const active=issues.filter(i=>s[i+'state']!=='Resolved')
 const healthy=ids.filter(i=>s[i+'status']==='Operational').length
 const rows=ids.flatMap(samples)
 const notice=s.announcement?'<div class="banner">'+esc(s.announcement)+'</div>':''
 const live=connected?'<span class="tag green">Live · '+new Date().toLocaleTimeString()+'</span>':'<span class="offline">Disconnected · last known data</span>'
 if(pub){root.innerHTML='<main class="public"><header>'+logo+live+'</header><h1>'+(!connected?'Status unavailable':!ids.length?'Awaiting monitors':healthy===ids.length?'All systems operational':healthy+' of '+ids.length+' services operational')+'</h1>'+notice+'<br>'+table()+'<p>Pass rate covers up to 120 checks per service. Demo services are simulated.</p></main>';return}
 if(selected&&!ids.includes(selected))selected=''
 const stats=[['Operational',healthy+' / '+ids.length,'Monitored services'],['Pass rate',ratio(rows),'Up to 120 checks each'],['P95 latency',pct(rows.map(r=>r[1]),.95),'All monitored services'],['Active incidents',active.length,'Open or acknowledged']]
 const overview='<div class="stats">'+stats.map(([k,v,t])=>'<article class="card"><small>'+k+'</small><strong>'+v+'</strong><p>'+t+'</p></article>').join('')+'</div>'+(ids.length?chart(ids.slice(0,6)):'')+table()
 const nav=['Overview','Monitors','Incidents','Activity','Publishing','Operations']
 const content=selected?detail(selected):page==='Overview'?(typeof mountOverview==='function'?'<div id="overview"></div>':overview):page==='Monitors'?table():page==='Incidents'?incidents():page==='Operations'?operations():page==='Activity'?'<section class="card"><h2>Workspace activity</h2>'+logs('events')+'</section>':'<section class="card"><h2>Public status page</h2><p>Service names, check history and your notice are visible to everyone.</p>'+notice+'<br>'+(edit()?btn('Edit notice','announce'):'')+'</section>'
 const scroll=document.querySelector('aside')?.scrollLeft||0,offset=document.querySelector('.table')?.scrollLeft||0
 root.innerHTML='<aside>'+logo+'<small>'+esc(s.workspace||'Main')+' · '+esc(s.role||'admin')+'</small>'+nav.map((n,i)=>btn('<i>'+['◫','⌁','△','≡','◎','⇄'][i]+'</i>'+n+(i===2&&active.length?' · '+active.length:''),'nav',n,page===n?'selected':'')).join('')+'<a target="_blank" rel="noopener" href="status">Public status ↗</a>'+(s.managed==='true'&&admin()?'<a href="/account?action=invite&amp;workspace='+esc(s.workspace.slice(4))+'">Invite teammate</a>':'')+btn('Sign out','logout')+'</aside><main><header><div><small>'+(s.managed==='true'?'PulseOps 3.0':'Operations')+' / '+(selected?'Monitors':page)+'</small><h1>'+(selected?esc(s[selected])+sim(selected):page==='Overview'?(s.managed==='true'?'Website overview':'Service overview'):page)+'</h1></div><div class="actions">'+live+(selected?btn('All monitors','nav','Monitors'):!admin()?'':btn(s.managed==='true'?'+ Monitor website':'+ Add monitor','add','','primary'))+'</div></header>'+content+'</main>'
 if(typeof mountOverview==='function'&&!selected&&page==='Overview')mountOverview(s,ids,stats)
 document.querySelector('aside').scrollLeft=scroll
 if(document.querySelector('.table'))document.querySelector('.table').scrollLeft=offset
}
function login(){
 if(root.querySelector('form'))return
 if(document.body?.dataset?.portal && location.pathname.startsWith('/w/org_')){
  const slug=location.pathname.split('/')[2].slice(4)
  root.innerHTML='<section class="login card">'+logo+'<h1>Team sign in</h1><a href="/account?action=login&amp;workspace='+encodeURIComponent(slug)+'">Sign in to '+esc(slug)+'</a></section>'
  return
 }
 root.innerHTML='<section class="login card">'+logo+'<h1>Operator sign in</h1>'+(document.body?.dataset?.portal?'<p><a href="/account">Create workspace</a> · <a href="/account?action=login">Team sign in</a> · <a href="/account?action=join">Join team</a></p>':'')+' <p>Use the key configured on your server.</p><form data-action="login"><label>Operator key<input required name="value" type="password" autocomplete="current-password"></label><div class="row"><a href="status">View public status ↗</a><button class="primary">Sign in</button></div></form></section>'
}
async function refresh(){
 const seq=++revision
 try{
  const res=await fetch(pub?'public':'api',{signal:AbortSignal.timeout(5000)})
  if(seq!==revision)return
  if(res.status===401){stream?.close();stream=null;modal.close();previous=null;s={};login();return}
  if(!res.ok)throw Error()
  const data=await res.json()
  if(seq!==revision)return
  if(!pub&&!stream&&typeof EventSource!=='undefined'){
   stream=new EventSource('events')
   stream.onmessage=()=>refresh()
  }
  s=data;connected=true;ids=list('ids');issues=list('issues')
  if(!pub&&previous&&issues[0]&&issues[0]!==previous)message('Incident opened · '+s[issues[0]])
  previous=issues[0]||'empty'
  render()
 }catch(e){connected=false;if(s.ids!==undefined)render();else message('Cannot reach server. Retrying…')}
}
async function post(data){
 try{
  const r=await fetch('api',{method:'POST',headers:{'X-Pulse':'1'},body:new URLSearchParams(data)})
  if(!r.ok){message(r.status===401?'Invalid key or expired session':r.status===429?'Wait two seconds before retrying':data.action==='add'&&s.managed==='true'?'Check your HTTPS URL, DNS TXT record and interval (30–3600 seconds).':'Check inputs, active incidents and dependencies.');return}
  modal.close();await refresh()
 }catch{message('Request failed. Check your connection.')}
}
document.addEventListener('submit',e=>{
 e.preventDefault()
 const f=e.target
 post({action:f.dataset.action,id:f.dataset.id||'',...Object.fromEntries(new FormData(f))})
})
document.addEventListener('click',e=>{
 const b=e.target.closest('[data-do]');if(!b)return
 const {do:a,id}=b.dataset
 if(a==='nav'||a==='detail'){page=a==='nav'?id:'Monitors';selected=a==='detail'?id:'';render();scrollTo(0,0);return}
 if(a==='example'){
  const fields=b.form.elements
  fields.target.value='https://github.com/Onkar3009/PulseOps'
  fields.value.value='PulseOps repository'
  fields.interval.value='300'
  fields.threshold.value='3000'
  return
 }
 if(a==='close'){modal.close();return}
 if(a==='export'){
  const report=[s[id],s[id+'state'],date(s[id+'start']),s[id+'cause'],'Owner: '+(s[id+'owner']||'Unassigned'),s[id+'end']?'Recovered '+date(s[id+'end']):'Active',...list(id+'notes').reverse()].join('\n')
  const link=document.createElement('a');link.href=URL.createObjectURL(new Blob([report],{type:'text/plain'}));link.download=id+'.txt';link.click();setTimeout(()=>URL.revokeObjectURL(link.href),1000);return
 }
 if(['slow','normal','fail'].includes(a)){post({action:'simulate',id,value:a});return}
 if(['logout','pause','ack'].includes(a)){post({action:a,id});return}
 let title={assign:'Assign an owner',maintenance:'Maintenance window',add:'Add monitor',remove:'Remove monitor?',note:'Investigation note',announce:'Public notice'}[a]
 let fields='<label>Message<input name="value" maxlength="400" '+(a==='note'?'required':'value="'+esc(s.announcement)+'"')+'></label>'
 if(a==='assign')fields='<label>Owner<input name="value" maxlength="60" value="'+esc(s[id+'owner'])+'"></label>'
 if(a==='maintenance')fields='<label>Minutes · enter 0 to end now<input name="value" type="number" min="0" max="1440" required value="30"></label>'
 if(a==='remove')fields='<p>This deletes the check history. Incident records remain.</p>'
 if(a==='add'){
  fields='<label>Service name<input required name="value" maxlength="48"></label><label>Approved endpoint<select name="target">'+list('targets').map(t=>'<option>'+esc(t)+'</option>').join('')+'</select></label><label>Check interval (seconds)<input name="interval" type="number" required min="10" max="3600" value="30"></label><label>Latency budget (ms)<input name="threshold" type="number" required min="50" max="6000" value="500"></label><label>Depends on<select name="parent"><option value="">None</option>'+ids.map(i=>'<option value="'+i+'">'+esc(s[i])+'</option>').join('')+'</select></label>'
  if(s.managed==='true'){
    title='Monitor a website'
    fields='<label>Website URL<input required name="target" inputmode="url" autocomplete="url" maxlength="256" placeholder="example.com"></label>'+
      '<p>Paste the final HTTPS homepage. PulseOps checks it every five minutes and looks for linked public pages, images and stylesheets. No website changes needed. Monitor names and results are public. Redirects are reported without following them.</p>'+
      '<button type="button" data-do="example">Try PulseOps on GitHub</button>'+
      '<details><summary>Advanced settings and custom paths</summary>'+
      fields.replace(/<label>Approved endpoint.*?<[/]label>/,'').replace('required name="value"','name="value" placeholder="Automatic"').replace('min="10"','min="30"').replace('value="30"','value="300"').replace('value="500"','value="3000"')+
      '<p>Optional: publish extra health checks with this homepage response header.</p><code>PulseOps-Monitor: /health, /checkout/status</code><p>Homepages require at least 300 seconds. For a custom path, add this TXT value at _pulseops.&lt;hostname&gt; and allow at least 30 seconds between checks.</p><code>'+esc(s.proof)+'</code></details>'
  }else if(!s.targets)fields='<p>No approved endpoints yet. Add a service to data/targets.properties and restart PulseOps. Example</p><code>OpenLab=http://127.0.0.1:8080/health</code>'
 }
 modal.innerHTML='<div class="row"><h2>'+title+'</h2>'+btn('Close','close')+'</div><form data-action="'+a+'" data-id="'+id+'">'+fields+((a==='add'&&!s.targets&&s.managed!=='true')?'':'<button class="primary">'+(a==='remove'?'Remove':a==='add'&&s.managed==='true'?'Start monitoring':'Save')+'</button>')+'</form>'
 modal.showModal()
})
refresh();setInterval(()=>{if(!stream||stream.readyState!==1)refresh()},2500);setInterval(()=>{if(stream?.readyState===1)refresh()},15000)
