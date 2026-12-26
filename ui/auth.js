import { createAuthClient } from '@neon/neon-js/auth'

const client = createAuthClient(location.origin+'/identity')
const form = document.querySelector('form')
const fields = form.elements
const output = document.querySelector('[role=status]')
const originalSubmit = form.onsubmit
const choice = fields.action
choice.add(new Option('Recover workspace password', 'recover'))
const panel = document.createElement('div')
panel.innerHTML = '<div class="providers"><button type="button" data-provider="google">Google</button><button type="button" data-provider="github">GitHub</button></div><label hidden>Email verification code<input autocomplete="one-time-code" inputmode="numeric"></label>'
fields.workspace.parentElement.after(panel)
const otp = panel.querySelector('input')
const recipientLabel = document.createElement('label')
recipientLabel.innerHTML='Teammate email (optional)<input type="email" name="recipient" autocomplete="off" placeholder="Leave blank for a private code">'
fields.workspace.parentElement.after(recipientLabel)
const recipient = fields.recipient
const mailing = ()=>choice.value==='invite' && recipient.value.trim().length>0
recipient.addEventListener('input',update)
const linkCode = new URLSearchParams(location.hash.slice(1)).get('invite')
if (choice.value==='join' && linkCode) {
  fields.code.value=linkCode
  history.replaceState(null,'',location.pathname+location.search)
}
const proceed = form.querySelector('button.primary')
const providers = panel.querySelector('.providers')
window.addEventListener('pageshow',event=>{
  if(event.persisted){
    sessionStorage.removeItem(storageKey)
    form.querySelectorAll('button').forEach(b=>b.disabled=false)
    output.textContent='Sign-in interrupted. Please try again.'
  }
})
const storageKey = 'pulseops.pending'
let sentTo = ''

function update() {
  sentTo = ''
  otp.value = ''
  otp.parentElement.hidden = true
  recipientLabel.hidden = choice.value!=='invite'
  recipientLabel.style.display = recipientLabel.hidden?'none':''
  recipient.disabled = recipientLabel.hidden
  if(choice.value==='invite'){
    fields.email.disabled=!mailing()
    fields.email.required=mailing()
    fields.email.parentElement.hidden=!mailing()
    fields.email.parentElement.style.display=mailing()?'':'none'
    fields.email.parentElement.firstChild.textContent='Owner email for confirmation'
    output.textContent=mailing()?'Confirm your owner identity with Google, GitHub or an email code to send this invitation.':'Leave the teammate email blank to generate a private code.'
  } else {
    fields.email.parentElement.firstChild.textContent='Email'
    fields.email.required=true
  }
  if(params.has('expired')&&choice.value==='join')output.textContent='Invitation expired or already used. Request a new invitation.'
  providers.hidden = !mailing() && !['login','create','join'].includes(choice.value)
  proceed.textContent = mailing() ? 'Send owner verification code' : ['create','join','recover'].includes(choice.value) ? 'Email me a verification code' : 'Continue'
  fields.password.parentElement.firstChild.textContent = choice.value === 'recover' ? 'New password' : 'Password'
  if (choice.value === 'recover') output.textContent = 'Verify your email to set a new password for this workspace.'
}
choice.addEventListener('change',update)
fields.email.addEventListener('input',update)
update()
async function run(task) {
  const buttons = form.querySelectorAll('button')
  buttons.forEach(b => b.disabled = true)
  output.textContent = 'Connecting…'
  try { await task() }
  catch (error) { output.textContent = error.message || 'Sign-in failed. Please try again.' }
  finally { buttons.forEach(b => b.disabled = false) }
}
async function finish(data) {
  let jwt
  const result = await client.getSession({fetchOptions:{onSuccess:ctx=>{
    jwt = ctx.response.headers.get('set-auth-jwt')
  }}})
  if (result.error) throw result.error
  if (!jwt && result.data?.user?.emailVerified) jwt = (await client.token()).data?.token
  const identity = jwt || result.data?.session?.token
  if (!identity || !result.data.user?.emailVerified) throw new Error('A verified identity is required. Check browser cookie permissions and try again.')
  data.set('identity',identity)
  if(data.get('action')==='invite'){
    try {await window.submitWorkspace(data)} finally {await client.signOut()}
  } else {
    await client.signOut()
    await window.submitWorkspace(data)
  }
}
panel.addEventListener('click',event=>{
  const provider = event.target.dataset.provider
  if (provider && !fields.workspace.value) {
    output.textContent = 'Enter your workspace address first.'
    fields.workspace.focus()
    return
  }
  if (!provider || !fields.workspace.reportValidity() || (choice.value === 'join' && !fields.code.reportValidity())) return
  const pending = {workspace:fields.workspace.value,action:choice.value,code:fields.code.value}
  if (mailing()) {
    if(!recipient.reportValidity())return
    pending.recipient=recipient.value.trim()
    pending.role=fields.role.value
  }
  sessionStorage.setItem(storageKey, JSON.stringify(pending))
  run(async()=>{
    const {error} = await client.signIn.social({provider,callbackURL:location.origin+'/account?complete=1',errorCallbackURL:location.origin+'/account?complete=1&error=cancelled'})
    if (error) throw error
  })
})
form.onsubmit = event=>{
  event.preventDefault()
  if (!mailing() && !['create','join','recover'].includes(choice.value)) return originalSubmit(event)
  const data = new URLSearchParams(new FormData(form))
  const email = fields.email.value.trim().toLowerCase()
  run(async()=>{
    if (sentTo !== email) {
      const {error} = await client.emailOtp.sendVerificationOtp({email,type:'sign-in'})
      if (error) throw error
      sentTo = email
      otp.parentElement.hidden = false
      otp.focus()
      proceed.textContent = 'Verify and continue'
      output.textContent = 'Enter the code sent to your email.'
      return
    }
    const {error} = await client.signIn.emailOtp({email,otp:otp.value.trim()})
    if (error) throw error
    await finish(data)
  })
}
if (new URLSearchParams(location.search).has('complete') && sessionStorage.getItem(storageKey)) {
  const pending = JSON.parse(sessionStorage.getItem(storageKey))
  sessionStorage.removeItem(storageKey)
  // Neon reads the single-use verifier from the callback URL during getSession.
  if (pending.recipient) {
    recipient.value=pending.recipient
    fields.role.value=pending.role
  }
  choice.value = pending.action
  choice.dispatchEvent(new Event('change'))
  fields.workspace.value = pending.workspace
  fields.code.value = pending.code
  run(async()=>{
    try {
      if (params.has('error')) throw new Error('Sign-in cancelled or declined. Choose a provider to retry.')
      await finish(new URLSearchParams(pending))
    } finally { history.replaceState(null,'','/account') }
  })
}
