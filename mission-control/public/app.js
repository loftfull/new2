import { monitorChannels } from './monitor.js';
const params=new URLSearchParams(location.search);
if(params.has('token')){ params.delete('token'); const q=params.toString(); history.replaceState(null,'',location.pathname+(q?`?${q}`:'')+location.hash); }
const $ = id => document.getElementById(id);
let lastStreamMessageAt = Date.now();
const fmt = value => value ? new Intl.DateTimeFormat('ru-RU',{dateStyle:'short',timeStyle:'medium'}).format(new Date(value)) : '—';
const ago = value => {
  if(!value) return '—'; const ms=Date.now()-new Date(value).getTime(); const m=Math.max(0,Math.floor(ms/60000));
  if(m<1) return 'только что'; if(m<60) return `${m} мин назад`; const h=Math.floor(m/60); return h<24?`${h} ч назад`:`${Math.floor(h/24)} дн назад`;
};
const esc = s => String(s ?? '').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#039;'}[c]));
function item(title, meta, url='#'){return `<a class="item" href="${esc(url)}" target="_blank" rel="noreferrer"><div class="item-title">${esc(title)}</div><div class="item-meta">${meta.map(esc).join('<span>•</span>')}</div></a>`}
function render(data){
  const channels=monitorChannels(data);
  $('githubLive').textContent=channels.github.label;
  $('githubLive').classList.toggle('error',channels.github.error);
  $('githubLive').title=channels.github.detail;
  $('agentHudLive').textContent=channels.agentHud.label;
  $('agentHudLive').classList.toggle('error',channels.agentHud.error);
  $('agentHudLive').title=channels.agentHud.detail;
  if(!data?.snapshot){$('subtitle').innerHTML=`<span class="error">Нет снимка состояния: ${esc(data?.error||'unknown')}</span>`;return;}
  const s=data.snapshot; const health=s.health||{};
  $('health').textContent=health.label||'UNKNOWN'; $('healthDot').className=`dot ${health.severity||''}`;
  $('healthMeta').textContent=`GitHub snapshot ${ago(s.generatedAt)} · branch recency: ${s.recency}`;
  $('branch').textContent=s.branch?.name||'—'; $('sha').textContent=s.branch?.sha?.slice(0,12)||'—';
  $('commitMessage').textContent=s.latestCommit?.message||'—'; $('commitDate').textContent=s.latestCommit?`${s.latestCommit.shortSha} · ${ago(s.latestCommit.date)}`:'—';
  $('ci').textContent=s.latestRun?`${s.latestRun.name} · ${s.latestRun.kind}`:'Нет workflow'; $('ciMeta').textContent=s.latestRun?`${ago(s.latestRun.updatedAt)} · runner: ${s.latestRun.runnerStarted?'started':'not started'}`:'—';
  const stages=s.stages||[];
  $('ledgerMeta').textContent=s.ledger?`Phase ${s.ledger.phase||'—'} · ${s.ledger.staleAgainstCommit?'STALE':(s.ledger.recency||'unknown')} · ${ago(s.ledger.updatedAt)}`:'ledger missing';
  $('ledgerMeta').classList.toggle('error',Boolean(s.ledger?.staleAgainstCommit));
  $('stages').innerHTML=stages.length?stages.map(st=>`<div class="stage"><div class="stage-top"><div><strong>${esc(st.title)}</strong><div class="stage-state">${esc(st.state||'unknown')}</div></div><span>${esc(st.progress??0)}%</span></div><div class="progress"><i style="width:${Math.max(0,Math.min(100,Number(st.progress)||0))}%"></i></div><div class="item-meta">evidence: ${esc(st.evidence||'—')}</div></div>`).join(''):'<div class="empty">Machine-readable stage ledger is missing.</div>';
  const ve=s.visualEvidence||{}; const va=ve.artifacts||[];
  const ev=(label,ok,detail)=>`<div class="evidence-card ${ok?'ok':'missing'}"><div class="evidence-label">${esc(label)}</div><strong>${ok?'AVAILABLE':'NOT AVAILABLE'}</strong><div class="muted">${esc(detail||'—')}</div></div>`;
  $('visualEvidence').innerHTML=[
    ev('REFERENCE',Boolean(ve.referenceAvailable),ve.referenceAvailable?'canonical repository reference locked':'reference missing'),
    ev('ACTUAL',Boolean(ve.actualAvailable),ve.actualAvailable?'real application render exists':'no real Roborazzi ACTUAL yet'),
    ev('DIFF',Boolean(ve.diffAvailable),ve.diffAvailable?'comparison evidence exists':'no real diff yet')
  ].join('') + (va.length?`<div class="artifact-list">${va.map(x=>`<a href="${esc(x.runUrl||ve.latestRunUrl||'#')}" target="_blank" rel="noreferrer">${esc(x.name)} · ${esc(Math.round((x.size||0)/1024))} KB</a>`).join('')}</div>`:'<div class="empty">Visual artifacts пока отсутствуют.</div>');
  $('agents').innerHTML=(s.agents||[]).map(a=>`<div class="agent"><div class="agent-top"><div><div class="agent-name">${esc(a.name)}</div><div class="agent-role">${esc(a.role)}</div></div><span class="state ${esc(a.state)}">${esc(a.state)}</span></div><div class="agent-detail">${esc(a.currentTask||a.detail||'—')}</div><div class="item-meta">evidence: ${esc(a.evidence)}</div></div>`).join('');
  $('agentCount').textContent=(s.agents||[]).length;
  $('prs').innerHTML=(s.pullRequests||[]).length?(s.pullRequests||[]).map(pr=>item(`#${pr.number} ${pr.title}`,[pr.draft?'DRAFT':'OPEN',`${pr.head} → ${pr.base}`,ago(pr.updatedAt)],pr.url)).join(''):'<div class="empty">Нет открытых PR</div>';
  $('commits').innerHTML=(s.commits||[]).map(c=>item(`${c.shortSha} ${c.message}`,[ago(c.date)],c.url)).join('');
  $('runs').innerHTML=(s.workflowRuns||[]).map(r=>item(`${r.name}: ${r.conclusion||r.status}`,[r.branch||'—',ago(r.updatedAt)],r.url)).join('');
  $('issues').innerHTML=(s.issues||[]).map(i=>item(`#${i.number} ${i.title}`,[...(i.labels||[]),ago(i.updatedAt)],i.url)).join('');
  $('statusDoc').textContent=s.autonomousStatus||'Файл docs/AUTONOMOUS_STATUS.md пока отсутствует в активной ветке.';
  $('generated').textContent=`snapshot: ${fmt(s.generatedAt)}`;
  const feed=(data.localAgents||[]).slice(-60).reverse();
  $('agentFeed').innerHTML=feed.length?feed.map(e=>`<div class="term-line">${esc(e.receivedAt?.slice(11,19)||'')} ${esc(e.provider||e.agent||e.type||'event')} ${esc(e.state||e.action||e.message||'')}</div>`).join(''):'<div class="empty">AgentHUD feed появится здесь, когда локальные Codex/Claude сессии активны.</div>';
}
async function pull(){try{const r=await fetch('/api/status',{cache:'no-store'});render(await r.json())}catch(e){$('subtitle').textContent='Ошибка связи с локальным Mission Control'}}
$('refresh').addEventListener('click',async()=>{await fetch('/api/refresh',{method:'POST'});await pull()});
const es=new EventSource('/events'); es.onmessage=e=>{lastStreamMessageAt=Date.now();try{render(JSON.parse(e.data));$('live').classList.remove('error');$('live').textContent='STREAM LIVE'}catch{}}; es.onerror=()=>{$('live').classList.add('error');$('live').textContent='STREAM ERROR'};
setInterval(()=>{const stale=Date.now()-lastStreamMessageAt>15000;$('live').classList.toggle('error',stale);if(stale)$('live').textContent='STREAM STALE'},3000);
pull();
