async function journey(key){

 const find=(selector,pattern)=>Array.from(document.querySelectorAll(selector)).find(e=>pattern.test(e.textContent.trim()))
 async function wait(label,fn){
  console.info("TEST STEP "+label)
  for(let i=0;i<150;i++){
   let result=fn()
   if(result)return result
   await new Promise(resolve=>setTimeout(resolve,100))
  }
  throw Error(label)
 }
 const click=async pattern=>(await wait(String(pattern),()=>find('button',pattern))).click()
 let result=''
 try{
  if(location.pathname==='/'){
  const field=await wait('login',()=>document.querySelector('input[type=password]'))
  field.value=key
  await click(/^Sign in$/)
  await wait('live probe',()=>find('tr',/PulseOps health.*Operational/s))
  await click(/^Checkout API$/)
  await click(/^Simulate outage$/)
  await wait('outage',()=>find('span.tag',/^Down$/))
  await click(/Incidents/)
  await wait('incident',()=>find('h2',/Checkout API.*503/))
  await click(/^Acknowledge$/)
  await wait('acknowledged',()=>find('span.tag',/^Acknowledged$/))
  await click(/Monitors/)
  await click(/^Checkout API$/)
  await click(/^Restore$/)
  await wait('restored',()=>find('section.card span.tag',/^Operational$/))
  await click(/Incidents/)
  await wait('resolved',()=>find('span.tag',/^Resolved$/))
  location.assign('/status')
  return
  }
  await wait('public status',()=>document.querySelector('h1')?.textContent==='All systems operational')
  result='PASS Edge sign-in, HTTP self-monitor, outage, incident, acknowledgement, recovery and public status'
 }catch(e){console.info('TEST FAILURE '+e.message);result='FAIL '+e.message}
 await fetch('/api',{method:'POST',headers:{'X-Pulse':'1'},body:new URLSearchParams({action:'announce',value:result})})
}
