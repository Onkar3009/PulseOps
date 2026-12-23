import React from 'react'
import {createRoot} from 'react-dom/client'

const palette=['#ac92ff','#51d8b5','#ffa967','#78b5ff','#e68ac3','#e4db82']

function Overview({state,ids,stats}){
  const rows=ids.map(id=>({
    id,name:state[id],status:state[id+'status'],demo:state[id+'sim']==='true',
    checks:(state[id+'samples']||'').split(',').filter(Boolean).map(v=>v.split(':').map(Number))
  }))
  const series=rows.slice(0,6)
  const max=Math.max(100,...series.flatMap(r=>r.checks.slice(0,60).map(c=>c[1])))
  return <>
    <div className="stats">{stats.map(([label,value,caption])=>
      <article key={label} className="card"><small>{label}</small><strong>{value}</strong><p>{caption}</p></article>)}</div>
    {!!series.length&&<section className="card">
      <div className="row"><h2>Response time</h2><p>0 – {max} ms · Last 60 checks</p></div>
      <svg className="chart" viewBox="0 0 1000 180" preserveAspectRatio="none" aria-label="Recent response times">
        {[11,52,94,135,176].map(y=><path key={y} d={'M0 '+y+'H1000'} stroke="#343646" strokeDasharray="4 5"/>)}
        {series.map(({id,checks},i)=><polyline key={id} fill="none" stroke={palette[i]} strokeWidth="2" vectorEffect="non-scaling-stroke"
          points={checks.slice(0,60).map((c,j)=>[998-j*996/59,176-c[1]*165/max]).join(' ')}/>)}
      </svg>
      <div className="actions">{series.map((r,i)=><span key={r.id} style={{color:palette[i]}}>● {r.name}</span>)}</div>
    </section>}
    <section className="card"><h2>Service health</h2>
      {!rows.length?<p className="empty">No monitors configured.</p>:<div className="table"><table>
        <thead><tr>{['Service','Status','Last 36 checks','Last latency','Pass rate'].map(x=><th key={x}>{x}</th>)}</tr></thead>
        <tbody>{rows.map(({id,name,status,demo,checks})=><tr key={id}>
          <td><button className="link" data-do="detail" data-id={id}>{name}</button>{demo&&<span className="sim">DEMO</span>}</td>
          <td><span className={'tag '+status}>{status}</span></td>
          <td><div className="bars">{Array.from({length:36},(_,i)=>{
            const c=checks[35-i]
            return <b key={i} className={c?(c[3]?'bad':'up'):''} title={c?new Date(c[0]).toLocaleString()+' · '+c[1]+' ms':''}/>
          })}</div></td>
          <td>{checks.length?checks[0][1]+' ms':'—'}</td>
          <td>{checks.length?(100*checks.filter(c=>!c[3]).length/checks.length).toFixed(2)+'%':'—'}</td>
        </tr>)}</tbody>
      </table></div>}
    </section>
  </>
}

let previous
window.mountOverview=(state,ids,stats)=>{
  previous?.unmount()
  previous=createRoot(document.getElementById('overview'))
  previous.render(<Overview state={state} ids={ids} stats={stats}/>)
}
