const vm=require('node:vm'),fs=require('node:fs'),assert=require('node:assert/strict')
const root={innerHTML:'',querySelector:()=>null}
const sandbox={location:{pathname:'/'},document:{querySelector:()=>root,addEventListener(){}},setInterval(){},fetch:()=>new Promise(()=>{}),AbortSignal}
vm.createContext(sandbox)
vm.runInContext(fs.readFileSync('web/app.js','utf8'),sandbox)
function run(code,expected){
 vm.runInContext(code,sandbox)
 assert(root.innerHTML.includes(expected),expected)
 assert(!root.innerHTML.includes('<script>'))
}
run("login()","Operator sign in")
run("connected=true;ids=['m1'];issues=['i1'];s={ids:'m1',m1:'<script>',m1samples:'100:30:200:0',m1status:'Operational',i1:'Checkout',i1state:'Open',i1start:'100'};render()","100.00%")
run("page='Monitors';render()","&lt;script&gt;")
run("page='Incidents';render()","Acknowledge")
run("page='Activity';render()","Workspace activity")
run("page='Publishing';render()","Edit notice")
run("selected='m1';render()","P95 30 ms")
console.log('PASS dashboard template tests')

run("selected='';page='Operations';render()","Webhook delivery")
run("page='Incidents';s.role='viewer';render()","Checkout")
assert(!root.innerHTML.includes('Acknowledge'))
run("s.role='responder';render()","Assign")
assert(!root.innerHTML.includes('+ Add monitor'))
console.log('PASS role-aware rendering')
