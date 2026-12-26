const form = document.querySelector('form')
const fields = form.elements
const statusLine = document.querySelector('[role=status]')
window.submitWorkspace = submitAccount
const params = new URLSearchParams(location.search)
fields.workspace.value = params.get('workspace') || ''
fields.action.value = params.get('action') || 'create'
function updateFields() {
  const action = fields.action.value
  const inviting = action === 'invite'
  for (const field of [fields.email, fields.password, fields.code, fields.role]) {
    field.disabled = field === fields.role ? !inviting : field === fields.code ? action !== 'join' : inviting || (field === fields.password && action === 'revoke')
    field.parentElement.hidden = field.disabled
    field.parentElement.style.display = field.disabled ? 'none' : ''
  }
  fields.password.autocomplete = action === 'login' ? 'current-password' : 'new-password'
  statusLine.textContent = inviting ? 'Sign in as the workspace owner first. Share each invitation privately.' : ''
}
fields.action.onchange = updateFields
updateFields()
form.onsubmit = async event => {
  event.preventDefault()
  const data = new URLSearchParams(new FormData(form))
  await submitAccount(data)
}
async function submitAccount(data) {
  const button = form.querySelector('button.primary')
  button.disabled = true
  try {
    const response = await fetch('/account', {method:'POST', headers:{'X-Pulse':'1'}, body:data})
    const result = await response.text()
    if (!response.ok) statusLine.textContent = result
    else if (data.get('action') === 'revoke') statusLine.textContent = result
    else if (data.get('action') === 'invite' && data.get('recipient')) statusLine.textContent='Invitation submitted for '+data.get('recipient')+'. The link is valid for 24 hours.'
    else if (data.get('action') === 'invite') statusLine.textContent = 'One-use invitation for ' + data.get('workspace') + ' (valid 24 hours) ' + result
    else if (/^\/w\/org_[a-z0-9_]+\/$/.test(result)) location.assign(result)
  } catch {
    statusLine.textContent = 'Connection interrupted. Try signing in before repeating signup.'
  } finally {
    button.disabled = false
  }
}
