// Design review only: the existing domain destinations stay navigable. No requests.
const refreshSample = new URLSearchParams(location.search).get('refresh');
let refreshMode = refreshSample, refreshTimer, searchVisible = false, refreshed = false, filterText = '';
function isRefreshSample(){ return (new URLSearchParams(location.search).get('entry') === 'actions' || ['cached','cold','failure'].includes(refreshSample)) && curr()==='domains'; }
function refreshGlyph(name){
  const drawings={search:'<circle cx="10" cy="10" r="6"/><path d="m15 15 5 5"/>',plus:'<path d="M12 4v16M4 12h16"/>',cloud:'<path d="M6 18a5 5 0 0 1-.6-10 7 7 0 0 1 13-1 5.5 5.5 0 0 1 .2 11Z"/>'};
  return '<svg aria-hidden="true" viewBox="0 0 24 24">'+drawings[name]+'</svg>';
}
function domainAddMenu(){
  return `<details class="domainAdd"><summary aria-label="添加域名">${refreshGlyph('plus')}</summary><div class="domainAddChoices"><small>添加域名</small><a href="#buy"><b>搜索与购买域名</b><small>查找可注册的域名和价格</small></a><button onclick="showHostedEntry()"><b>托管已有域名</b><small>将已有域名接入 Cloudflare</small></button></div></details>`;
}
function showHostedEntry(){
  q('.domainAdd').open=false;
  openSheet('<h3>托管已有域名</h3><p>此入口对应 App 现有的创建 Zone 流程，不是购买域名。</p><p class="note">仅演示入口，不会创建托管区域。</p><div class="actions">'+button('返回列表','closeSheet()')+'</div>');
}
document.addEventListener('click',e=>{const menu=document.querySelector('.domainAdd[open]');if(menu && !menu.contains(e.target))menu.open=false});
document.addEventListener('keydown',e=>{const menu=document.querySelector('.domainAdd[open]');if(e.key==='Escape' && menu){menu.open=false;menu.querySelector('summary').focus()}});
function refreshHeader(){
  return `<div class="rToolbar"><h2>域名</h2><span class="rActivity" role="status"></span><button class="rAccount" onclick="chooseAccount()">${refreshGlyph('cloud')}主账号</button><button aria-label="搜索域名" onclick="toggleDomainFilter()">${refreshGlyph('search')}</button>${domainAddMenu()}</div><small class="rStamp"></small><label class="rFilter">${refreshGlyph('search')}<input type="search" placeholder="筛选现有域名" aria-label="筛选已加载域名" oninput="filterText=this.value;paintRefresh()"></label>`;
}
function toggleDomainFilter(){
  searchVisible=!searchVisible;if(!searchVisible){filterText='';q('.rFilter input').value='';}
  paintRefresh();if(searchVisible)q('.rFilter input').focus();
}
function paintRefresh(){
  if(!isRefreshSample())return;
  const cold=refreshMode==='cold',busy=cold||refreshMode==='cached',fail=refreshMode==='failure';
  const lamp=q('.rActivity');lamp.classList.toggle('busy',busy);lamp.setAttribute('aria-label',busy?'正在刷新域名':'');
  q('.rStamp').textContent=cold?'主账号 · Cloudflare':(refreshed?'最近同步 · 刚刚':'本地缓存 · 09:38');
  q('.rFilter').hidden=!searchVisible;
  const match='example.com'.includes(filterText.trim().toLowerCase());
  const denied=new URLSearchParams(location.search).get('registrar')==='denied';
  const owned=denied ? panel(ownedPermissionRow()) : (match ? panel(jump('example.com','到期日 '+expiry(),'renew')) : '');
  const hosted=match ? panel(jump('example.com','已激活','zone')) : '<p class="hint">没有匹配的域名</p>';
  const issue=fail ? '<div class="rIssue">未能刷新，保留上次列表。<button onclick="startRefreshSample(&quot;cached&quot;)">重试</button></div>' : '';
  q('#app article').innerHTML=sec('DNS 托管')+(cold?'':issue+hosted)+(!cold&&!owned?'':sec('注册与续费')+(cold?'':owned));
}
function startRefreshSample(mode){
  clearTimeout(refreshTimer);refreshMode=mode;refreshed=false;paintRefresh();
  if(mode==='cached'||mode==='cold')refreshTimer=setTimeout(()=>{
    refreshMode='idle';refreshed=true;paintRefresh();
  },4800);
}
function renderRefreshSample(){
  app.classList.add('rScreen');app.querySelector('header').innerHTML=refreshHeader();q('.rFilter input').value=filterText;
  paintRefresh();if(!refreshTimer)startRefreshSample(refreshMode);
}
