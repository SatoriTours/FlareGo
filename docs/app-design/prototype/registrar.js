// Review fixtures only: no network, payment or persistent state.
const candidates = [
  {name:'example.net', price:'10.11', zone:'newDns'},
  {name:'example.org', price:'9.48', zone:'orgDns'},
];
const orders = {}, addresses = {};
let keyword = '', submitted = '', renewed = false;
const demoNote = '<p class="hint">设计预览 · 示例数据，不会扣款或修改云端。</p>';
const lockSvg = '<svg aria-hidden="true" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><rect x="5" y="10" width="14" height="11" rx="3"/><path d="M8 10V7a4 4 0 0 1 8 0v3m-4 5v2"/></svg>';

function domainScenario(){
  const p = new URLSearchParams(location.search);
  const mode = p.get('domain');
  const regDenied = p.get('registrar') === 'denied' || mode === 'registrar-denied';
  const autoRenewParam = p.get('autorenew');
  if (mode === 'hosted') return {mode:'hosted', hasZone:true, dnsWritable:true, hasRegistrar:false, zoneDenied:false, registrarDenied:false, autoRenew:null};
  if (mode === 'unhosted') return {mode:'unhosted', hasZone:false, dnsWritable:false, hasRegistrar:true, zoneDenied:false, registrarDenied:false, autoRenew:null};
  if (mode === 'dns-denied') return {mode:'dns-denied', hasZone:false, dnsWritable:false, hasRegistrar:true, zoneDenied:true, registrarDenied:false, autoRenew:autoRenewParam==='none'?null:'关闭'};
  if (mode === 'dns-readonly') return {mode:'dns-readonly', hasZone:true, dnsWritable:false, hasRegistrar:true, zoneDenied:false, registrarDenied:false, autoRenew:autoRenewParam==='none'?null:'关闭'};
  if (regDenied) return {mode:'registrar-denied', hasZone:true, dnsWritable:true, hasRegistrar:false, zoneDenied:false, registrarDenied:true, autoRenew:null};
  return {mode:'matched', hasZone:true, dnsWritable:true, hasRegistrar:true, zoneDenied:false, registrarDenied:false, autoRenew:autoRenewParam==='none'?null:'关闭'};
}

function domainDirectory(){
  const owned = candidates.filter(c=>orders[c.zone]==='done');
  const sc = domainScenario();
  const hostedRows = sc.zoneDenied
    ? dnsPermissionRow()
    : (sc.hasZone ? jump('example.com','已激活 · DNS 解析','zone') : '<div class="row">暂无本账号托管域名<small>未接入 DNS</small></div>') +
      owned.map(c=>jump(c.name,'解析记录',c.zone)).join('');
  const regRows = jump('搜索与购买','查域名及价格','buy') +
    (sc.registrarDenied
      ? ownedPermissionRow()
      : (sc.hasRegistrar ? jump('example.com','到期日 '+expiry()+' · 续费','renew') : ''));
  return sec('DNS 托管')+panel(hostedRows)+
    sec('域名注册与续费')+panel(regRows)+demoNote;
}

// Only the registered-domain list is denied; the hosted-zone section is independent.
function ownedPermissionRow(){
  return `<button class="reg-owned-row" onclick="ownedPermissionDetails()"><b>已注册域名</b><span class="reg-lock">${lockSvg}需授权</span><span aria-hidden="true">›</span></button>`;
}
function dnsPermissionRow(){
  return `<button class="reg-owned-row" onclick="dnsPermissionDetails()"><b>DNS 托管列表</b><span class="reg-lock">${lockSvg}需授权</span><span aria-hidden="true">›</span></button>`;
}
function ownedPermissionDetails(){
  openSheet('<h3>已注册域名</h3><p>当前 Token 无法读取这个账号的注册域名列表。</p><p class="note">请检查 Token 的读取权限和账号范围，调整后再重新读取。</p><p role="status" id="owned-retry"></p><div class="actions"><button class="quiet" onclick="closeSheet()">关闭</button>'+button('重新读取','retryOwnedPreview()')+'</div>');
}
function dnsPermissionDetails(){
  openSheet('<h3>DNS 托管与解析</h3><p>当前 Token 无法读取此域名的 DNS 托管信息与解析记录，不代表该域名没有解析记录。</p><p class="note">请检查 Token 的 Zone 与 DNS 读取权限，调整后再重新读取。</p><p role="status" id="dns-sheet-retry"></p><div class="actions"><button class="quiet" onclick="closeSheet()">关闭</button>'+button('重新读取','retryDnsSheetPreview()')+'</div>');
}
function retryOwnedPreview(){
  q('#owned-retry').textContent='仍无读取权限（演示）';
}
function retryDnsSheetPreview(){
  q('#dns-sheet-retry').textContent='仍无 DNS 读取权限（演示）';
}

function buyDomain(){
  return '<form role="search" class="reg-search" onsubmit="findDomain();return false"><input type="search" id="reg-key" aria-label="域名或关键词" placeholder="输入域名或关键词" enterkeyhint="search" autocapitalize="none" autocomplete="off" spellcheck="false" maxlength="100" required oninput="editKeyword(this.value)"><button aria-label="搜索域名"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><circle cx="10.5" cy="10.5" r="6.5"/><path d="m16 16 5 5"/></svg></button></form><div id="reg-results" aria-live="polite">'+domainResults()+'</div>'+demoNote;
}
function editKeyword(value){
  keyword=value;
  if(submitted!==keyword.trim().toLowerCase()){submitted='';q('#reg-results').innerHTML=domainResults()}
}
function findDomain(){
  keyword=q('#reg-key').value.trim();submitted=keyword.toLowerCase();render();
}
function domainResults(){
  if(!submitted)return '<p class="hint">试试 example，或输入完整域名。</p>';
  if(submitted==='example.com')return sec('搜索结果')+panel(jump('example.com','当前账号已注册 · 管理 DNS','zone'));
  const matches=candidates.filter(c=>c.name===submitted||c.name.split('.')[0]===submitted);
  if(!matches.length)return sec('未找到匹配的域名')+'<p class="hint">更换关键词或后缀再试。此设计稿使用 example 示例。</p>';
  return sec('搜索结果 · '+matches.length+' 个')+panel(matches.map(c=>{
    const stage=orders[c.zone];
    if(stage==='done')return jump(c.name,'已注册 · 管理 DNS',c.zone);
    const pending=stage==='pending';
    return '<button class="reg-result" onclick="openCandidate('+candidates.indexOf(c)+')"><span><strong>'+c.name+'</strong><small>'+(pending?'已提交，不会重复购买':'首年参考价 · USD '+c.price)+'</small></span><span class="reg-status">'+(pending?'查看进度':'可注册')+'　›</span></button>';
  }).join(''))+'<p class="hint">点选域名查看当前价格，不会立即扣款。</p>';
}
function openCandidate(i){
  const c=candidates[i];
  if(orders[c.zone]==='pending'){showOrder(i);return}
  if(orders[c.zone])return;
  openSheet('<h3>确认购买 '+c.name+'？</h3>'+row('付款账号',account)+row('实时核价 · 注册 1 年','USD '+c.price)+row('当前续费价','USD '+c.price+' / 年')+row('自动续费','关闭')+'<p>确认后从账号默认付款方式扣款，注册成功后不可退款。</p><div class="actions">'+cancel+button('确认支付 USD '+c.price,'placeDemoOrder('+i+')')+'</div>'+demoNote);
}
function placeDemoOrder(i){
  const c=candidates[i];if(orders[c.zone])return;
  orders[c.zone]='pending';q('#reg-results').innerHTML=domainResults();showOrder(i);
}
function showOrder(i){
  const c=candidates[i];
  openSheet('<h3>正在注册 '+c.name+'</h3><p>请求已受理，不要重复付款。可以返回搜索，稍后从此域名查看结果。</p><div class="actions">'+button('返回列表','closeSheet()')+button('查询注册结果','finishOrder('+i+')')+'</div>'+demoNote);
}
function finishOrder(i){
  const c=candidates[i];orders[c.zone]='done';q('#reg-results').innerHTML=domainResults();
  openSheet('<h3>'+c.name+' 已注册</h3><p>为新域名添加第一条解析记录，或返回列表继续搜索。</p><div class="actions">'+button('返回列表','closeSheet()')+button('配置 DNS 解析','openPurchasedDns('+i+')')+'</div>'+demoNote);
}
function openPurchasedDns(i){
  const c=candidates[i];if(orders[c.zone]!=='done')return;
  history.replaceState({navSource:'buy'},'','#'+c.zone);render();
}

// Unified domain object (example.com): DNS primary + Registrar/Renewal secondary.
function expiry(){return renewed?'2028-06-15':'2027-06-15'}
let renewedAtProvider = false;
let domainSubView = null; // null | 'all-dns' | 'settings' | 'security'
let domainDnsFilter = '';
let domainBusy = false;
let domainBusyLabel = '';
let domainBusyTimer = null;
let domainCheckedAt = null;
let renewFeedback = null;
let renewForceFail = new URLSearchParams(location.search).get('renew') === 'error';
let dnsRetryFeedback = null;
let regRetryFeedback = null;
let domainOpenRecords = new Set();
let domainLastRoute = '';

const DNS_QUICK_TYPES = ['A', 'AAAA', 'CNAME', 'TXT', 'MX'];
const DNS_PROXY_TYPES = new Set(['A', 'AAAA', 'CNAME']);
const DNS_TTL_PRESETS = ['1', '60', '300', '3600'];
let dnsNextSeq = 3;
let dnsRecords = defaultDnsRecords();
let dnsFormState = null;
let dnsFormReturnView = null;
let dnsAutoEditConsumed = false;

function defaultDnsRecords(){
  return [
    {id:'rec-1', host:'www', type:'A', target:'192.0.2.10', proxied:true, ttl:1, priority:null},
    {id:'rec-2', host:'@', type:'MX', target:'mail.example.com', proxied:false, ttl:1, priority:10},
  ];
}

function escHtml(v){
  return String(v == null ? '' : v)
    .replace(/&/g,'&amp;')
    .replace(/</g,'&lt;')
    .replace(/>/g,'&gt;')
    .replace(/"/g,'&quot;')
    .replace(/'/g,'&#39;');
}

function normalizeDnsHost(raw){
  const t = String(raw || '').trim().toLowerCase().replace(/\.+$/, '');
  if (!t || t === '@' || t === 'example.com') return '@';
  if (t.endsWith('.example.com')) {
    const sub = t.slice(0, -'.example.com'.length);
    return sub || '@';
  }
  return t;
}

function fullDnsHost(host){
  return host === '@' ? 'example.com (@)' : host + '.example.com';
}

function formatDnsTtl(ttl, proxied){
  if (proxied || ttl === 1) return '自动';
  if (ttl === 60) return '1 分钟（60 秒）';
  if (ttl === 300) return '5 分钟（300 秒）';
  if (ttl === 3600) return '1 小时（3600 秒）';
  return ttl + ' 秒';
}

function enrichRecord(rec){
  const proxied = DNS_PROXY_TYPES.has(rec.type) && Boolean(rec.proxied);
  return {
    id: rec.id,
    host: rec.host,
    fullHost: fullDnsHost(rec.host),
    type: rec.type,
    typeClass: 'is-' + rec.type.toLowerCase(),
    target: rec.target,
    proxied,
    proxyLabel: proxied ? '已代理' : '仅 DNS',
    proxyDesc: proxied
      ? '已代理（经 Cloudflare 代理）'
      : (DNS_PROXY_TYPES.has(rec.type) ? '仅 DNS（直连解析）' : '仅 DNS（此类型不支持代理）'),
    ttl: rec.ttl,
    ttlLabel: formatDnsTtl(rec.ttl, proxied),
    priority: rec.type === 'MX' ? rec.priority : null,
  };
}

function domainRecords(){
  return dnsRecords.map(enrichRecord);
}

function toggleDomainRecord(id, isOpen){
  if (isOpen) domainOpenRecords.add(id);
  else domainOpenRecords.delete(id);
}

function renderRecordItem(r, writable){
  const openAttr = domainOpenRecords.has(r.id) ? ' open' : '';
  const safeId = escHtml(r.id);
  const actionsHtml = writable
    ? `<div class="dnRecActions">
        <button class="dnActEdit" onclick="openDnsForm('patch','${safeId}')">编辑</button>
        <button class="dnActQuiet" onclick="openDnsForm('replace','${safeId}')">完整替换</button>
        <button class="dnActDanger" onclick="openDnsDelete('${safeId}')">删除记录</button>
      </div>`
    : '<p class="dnRecNote">当前仅具备 DNS 只读权限，不可编辑或删除记录。</p>';
  return `<details class="dnRec" data-rec="${safeId}"${openAttr} ontoggle="toggleDomainRecord('${safeId}', this.open)">
    <summary class="dnRecHead">
      <div class="dnRecTop">
        <span class="dnType ${escHtml(r.typeClass)}">${escHtml(r.type)}</span>
        <span class="dnHost">${escHtml(r.host)}</span>
        <span class="dnRecEnd">
          <span class="dnProxy ${r.proxied?'is-proxied':'is-dns'}"><i></i>${escHtml(r.proxyLabel)}</span>
          <span class="dnChev" aria-hidden="true">⌄</span>
        </span>
      </div>
      <div class="dnRecTarget">${escHtml(r.target)}</div>
    </summary>
    <div class="dnRecBody">
      <dl class="dnKV">
        <div class="dnKVRow"><dt>主机名</dt><dd>${escHtml(r.fullHost)}</dd></div>
        <div class="dnKVRow"><dt>类型</dt><dd>${escHtml(r.type)}</dd></div>
        <div class="dnKVRow"><dt>目标</dt><dd><code>${escHtml(r.target)}</code></dd></div>
        <div class="dnKVRow"><dt>代理状态</dt><dd>${escHtml(r.proxyDesc)}</dd></div>
        <div class="dnKVRow"><dt>TTL</dt><dd>${escHtml(r.ttlLabel)}</dd></div>
        ${r.priority !== null && r.priority !== undefined ? `<div class="dnKVRow"><dt>MX 优先级</dt><dd>${escHtml(r.priority)}</dd></div>` : ''}
      </dl>
      ${actionsHtml}
    </div>
  </details>`;
}

function renderEmptyDnsBody(writable){
  return `<div class="dnEmptyCard">
    <b>暂无 DNS 解析记录</b>
    <p>${writable ? '可以添加一条新的解析记录，或恢复演示初始记录。' : '当前列表中没有 DNS 解析记录。'}</p>
    ${writable ? `<div class="dnEmptyActions">
      <button class="dnAddInline" onclick="openDnsForm('create')">＋ 添加记录</button>
      <button class="dnFbLink" onclick="resetSampleDnsRecords()">恢复示例记录</button>
    </div>` : ''}
  </div>`;
}

function renderDnsSection(sc){
  if (sc.hasZone) {
    const recs = domainRecords();
    const countLabel = recs.length + ' 条' + (sc.dnsWritable ? '' : ' · 仅查看');
    const bodyHtml = recs.length
      ? recs.map(r => renderRecordItem(r, sc.dnsWritable)).join('')
      : renderEmptyDnsBody(sc.dnsWritable);
    const footHtml = sc.dnsWritable
      ? `<div class="dnCardFootBar">
          <button class="dnAddInline" onclick="openDnsForm('create')">＋ 添加记录</button>
          <button class="dnFootLink" onclick="openDomainSubView('all-dns')">查看全部记录 <span aria-hidden="true">›</span></button>
        </div>`
      : `<button class="dnCardFoot" onclick="openDomainSubView('all-dns')">
          <span>查看全部记录</span>
          <span class="dnArrow" aria-hidden="true">›</span>
        </button>`;
    return `<section class="dnDnsSec" id="dn-dns" aria-label="DNS 解析">
      <div class="dnCard">
        <div class="dnCardHead">
          <h3>DNS 解析</h3>
          <span class="dnCardCount">${escHtml(countLabel)}</span>
        </div>
        ${bodyHtml}
        ${footHtml}
      </div>
    </section>
    <section aria-label="站点设置与安全">
      <div class="dnSecHead"><h3>站点与安全</h3></div>
      <div class="dnCard">
        <button class="dnNavRow" onclick="openDomainSubView('settings')">
          <span class="dnNavMain"><b>站点设置</b><small>最低 TLS 1.2 · Cloudflare 名称服务器</small></span>
          <span class="dnArrow" aria-hidden="true">›</span>
        </button>
        <button class="dnNavRow" onclick="openDomainSubView('security')">
          <span class="dnNavMain"><b>安全</b><small>DNSSEC 已启用 · Universal SSL 已开启</small></span>
          <span class="dnArrow" aria-hidden="true">›</span>
        </button>
      </div>
    </section>`;
  }
  if (sc.zoneDenied) {
    return `<section class="dnDnsSec" id="dn-dns" aria-label="DNS 解析">
      <div class="dnSecHead"><h3>DNS 解析</h3></div>
      <div class="dnStateCard">
        <div class="dnStateHead"><span class="dnLockBadge">${lockSvg}需授权</span><b>无法读取 DNS 解析与站点设置</b></div>
        <p>当前 Token 无权读取此域名的 DNS 与站点信息，不代表此域名没有解析记录。</p>
        ${dnsRetryFeedback ? `<div class="dnFeedback is-neutral" role="status"><p>${dnsRetryFeedback}</p><div class="dnFbActions"><button class="dnFbLink" onclick="dnsRetryFeedback=null;refreshDomainDetail()">收起</button></div></div>` : ''}
        <div class="dnStateActions">
          <button class="dnStateBtn" onclick="retryDnsSection()" ${domainBusy?'disabled':''}>${domainBusy?'正在重试…':'重新读取'}</button>
          <button class="dnFbLink" onclick="dnsPermissionDetails()">查看权限说明</button>
        </div>
      </div>
    </section>`;
  }
  return `<section class="dnDnsSec" id="dn-dns" aria-label="DNS 解析">
    <div class="dnSecHead"><h3>DNS 解析</h3></div>
    <div class="dnStateCard">
      <div class="dnStateHead"><b>未在本账号托管 DNS</b></div>
      <p>此域名尚未接入本账号的 DNS 托管，因此不展示解析记录、站点设置或安全配置；这不代表当前没有解析记录。</p>
    </div>
  </section>`;
}

function renderRenewFeedback(){
  if (!renewFeedback) return '';
  const f = renewFeedback;
  const actions = [];
  if (f.retryable) actions.push('<button class="dnFbBtn" onclick="retryRefreshExpiry()">重试</button>');
  if (f.reopen) actions.push('<button class="dnFbBtn" onclick="simulateRenewal()">再试一次</button>');
  if (f.resettable) actions.push('<button class="dnFbLink" onclick="resetRenewDemo()">重置演示</button>');
  actions.push('<button class="dnFbLink" onclick="dismissRenewFeedback()">收起</button>');
  return `<div class="dnFeedback is-${f.kind}" role="status">
    ${f.title ? '<b>'+f.title+'</b>' : ''}
    <p>${f.body}</p>
    <div class="dnFbActions">${actions.join('')}</div>
  </div>`;
}

function renderRegistrarSection(sc, entry){
  const arrivedRegistrar = entry === 'registrar';
  const showBackToDns = arrivedRegistrar && (sc.hasZone || sc.zoneDenied);
  const focusClass = arrivedRegistrar ? ' is-focused' : '';
  const headRight = showBackToDns
    ? '<button class="dnLinkAction" onclick="scrollToDnsSection()">↑ 查看 DNS 解析</button>'
    : '';
  const originBadge = arrivedRegistrar && sc.hasRegistrar
    ? '<span class="dnOriginTag">续费入口</span>'
    : '';

  if (sc.hasRegistrar) {
    const syncText = domainBusy
      ? '正在核对到期日…'
      : (domainCheckedAt ? '已核对 · ' + domainCheckedAt : '续费后返回核对');
    const suggestCheck = renewedAtProvider && !renewed;
    return `<section class="dnRegSec${focusClass}" id="rn-registrar" aria-label="注册与续费">
      <div class="dnSecHead">
        <h3>注册与续费 ${originBadge}</h3>
        ${headRight}
      </div>
      <div class="dnCard">
        <div class="dnExpiryHead">
          <div>
            <div class="dnExpiryLabel">到期日</div>
            <div class="dnExpiryValWrap">
              <span class="dnExpiryDate">${expiry()}</span>
              ${renewed ? '<span class="dnUpdatedPill">已更新</span>' : ''}
            </div>
          </div>
          <div class="dnSyncMeta">${syncText}</div>
        </div>
        <div class="dnMetaRows">
          <div class="dnMetaRow"><span>注册商</span><strong>Cloudflare Registrar</strong></div>
          ${sc.autoRenew ? `<div class="dnMetaRow"><span>自动续费</span><strong>${sc.autoRenew}</strong></div>` : ''}
        </div>
        <div class="dnRegBody">
          ${renderRenewFeedback()}
          <p class="dnCopy">续费与付款仅在 Cloudflare 官方控制台完成；完成后返回此页核对到期日。</p>
          <details class="dnGuide">
            <summary>官网续费步骤参考</summary>
            <ol>
              <li>在 Cloudflare 官方控制台打开 example.com 的域名管理页</li>
              <li>核对续费年限与费用后在官网完成付款</li>
              <li>返回本页，点击「刷新到期日」核对是否更新</li>
            </ol>
          </details>
          <div class="dnActions">
            <button class="dnBtnPrimary" onclick="simulateRenewal()">去 Cloudflare 续费 ↗</button>
            <button class="dnBtnSecondary${suggestCheck?' is-suggested':''}" onclick="refreshExpiry()" ${domainBusy?'disabled':''}>${domainBusy?'正在核对到期日…':'刷新到期日'}</button>
          </div>
        </div>
      </div>
    </section>`;
  }

  if (sc.registrarDenied) {
    return `<section class="dnRegSec${focusClass}" id="rn-registrar" aria-label="注册与续费">
      <div class="dnSecHead"><h3>注册与续费</h3>${headRight}</div>
      <div class="dnStateCard">
        <div class="dnStateHead"><span class="dnLockBadge">${lockSvg}需授权</span><b>无法读取注册与续费信息</b></div>
        <p>当前 Token 无权读取已注册域名列表，无法确认此域名是否在 Cloudflare 注册或可续费；不会误报为未注册或可续费。</p>
        ${regRetryFeedback ? `<div class="dnFeedback is-neutral" role="status"><p>${regRetryFeedback}</p><div class="dnFbActions"><button class="dnFbLink" onclick="regRetryFeedback=null;refreshDomainDetail()">收起</button></div></div>` : ''}
        <div class="dnStateActions">
          <button class="dnStateBtn" onclick="retryRegistrarSection()" ${domainBusy?'disabled':''}>${domainBusy?'正在重试…':'重新读取'}</button>
          <button class="dnFbLink" onclick="ownedPermissionDetails()">查看权限说明</button>
        </div>
      </div>
    </section>`;
  }

  return `<section class="dnRegSec${focusClass}" id="rn-registrar" aria-label="注册与续费">
    <div class="dnSecHead"><h3>注册与续费</h3>${headRight}</div>
    <div class="dnStateCard">
      <div class="dnStateHead"><b>仅在本账号托管 DNS</b></div>
      <p>未匹配到本账号的 Cloudflare Registrar 注册记录，不提供官方续费入口；如需续费或查看到期日，请前往原域名注册商。</p>
    </div>
  </section>`;
}

function renderAllDnsListContent(sc, all, list){
  if (!all.length) return renderEmptyDnsBody(sc.dnsWritable);
  if (!list.length) return '<div class="dnEmptyFilter"><span>没有匹配的解析记录</span><button class="dnStateBtn" onclick="clearDomainDnsFilter()">清除筛选</button></div>';
  return list.map(r => renderRecordItem(r, sc.dnsWritable)).join('');
}

function renderDomainSubView(){
  const sc = domainScenario();
  if (domainSubView === 'dns-form') return renderDnsEditorBody();
  if (domainSubView === 'dns-preview') return renderDnsPreviewBody();
  if (domainSubView === 'all-dns') {
    const qText = domainDnsFilter.trim().toLowerCase();
    const all = domainRecords();
    const list = qText
      ? all.filter(r => (r.host + ' ' + r.fullHost + ' ' + r.type + ' ' + r.target + ' ' + r.proxyLabel).toLowerCase().includes(qText))
      : all;
    return `<div class="dnPage">
      <div class="dnSubHeader">
        <h3>全部 DNS 解析 <span class="dnCount">${list.length} / ${all.length} 条</span></h3>
        ${sc.dnsWritable ? '<button class="dnAddInline" onclick="openDnsForm(\'create\')">＋ 添加记录</button>' : ''}
      </div>
      <label class="dnSearchBox">
        <svg aria-hidden="true" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#5c7264" stroke-width="1.9"><circle cx="10.5" cy="10.5" r="6.5"/><path d="m16 16 5 5"/></svg>
        <input type="search" id="dn-dns-filter" aria-label="筛选解析记录" placeholder="筛选主机名、类型或目标" oninput="updateDomainDnsFilter(this.value)">
      </label>
      <div class="dnCard" id="dn-all-list">
        ${renderAllDnsListContent(sc, all, list)}
      </div>
      <p class="dnFootNote">${sc.dnsWritable ? '本地交互示例，支持 A / AAAA / CNAME / TXT / MX 新增、编辑、替换与删除，不访问云端。' : '当前为 DNS 只读权限示例，仅支持查看与筛选，不显示写入入口。'}</p>
    </div>`;
  }
  if (domainSubView === 'settings') {
    return `<div class="dnPage">
      <div class="dnSubHeader"><h3>站点设置</h3></div>
      <div class="dnCard">
        ${expand('最低 TLS','1.2',row('当前设置','TLS 1.2'))}
        ${expand('名称服务器','Cloudflare',row('NS','<code>ada.ns.cloudflare.com</code>'))}
      </div>
      <p class="dnFootNote">只读示例，不修改站点设置。</p>
    </div>`;
  }
  if (domainSubView === 'security') {
    return `<div class="dnPage">
      <div class="dnSubHeader"><h3>安全</h3></div>
      <div class="dnCard">
        ${expand('DNSSEC','已启用',row('算法','13'))}
        ${row('Universal SSL','已开启')}
      </div>
      <p class="dnFootNote">只读示例，不修改安全配置。</p>
    </div>`;
  }
  return '';
}

function maybeAutoOpenDnsEditor(sc){
  if (dnsAutoEditConsumed || domainSubView || !sc.hasZone || !sc.dnsWritable) return;
  const target = new URLSearchParams(location.search).get('edit');
  if (!target) return;
  dnsAutoEditConsumed = true;
  if (target === 'www') initDnsFormState('patch', 'rec-1', null);
  else if (target === 'mx') initDnsFormState('patch', 'rec-2', null);
  else if (target === 'new') initDnsFormState('create', null, null);
}

function domainDetail(entry){
  const sc = domainScenario();
  maybeAutoOpenDnsEditor(sc);
  if (domainSubView && !sc.hasZone) domainSubView = null;
  if ((domainSubView === 'dns-form' || domainSubView === 'dns-preview') && (!sc.dnsWritable || !dnsFormState)) domainSubView = null;
  if (domainSubView) return renderDomainSubView();
  return `<div class="dnPage">
    ${renderDnsSection(sc)}
    ${renderRegistrarSection(sc, entry)}
    <p class="dnFootNote">设计预览 · 示例数据，不访问云端，不会扣款或修改配置。</p>
  </div>`;
}

function editorContextLine(s){
  if (!s) return 'example.com';
  if (s.mode === 'create') return 'example.com';
  const existing = s.recordId ? dnsRecords.find(r => r.id === s.recordId) : null;
  const host = existing ? existing.host : normalizeDnsHost(s.host);
  const full = host === '@' ? 'example.com' : host + '.example.com';
  return full + ' · ' + s.type;
}

function mountDomainDetail(routeId, preserveScroll){
  const sc = domainScenario();
  const header = app.querySelector('header');
  const article = app.querySelector('article');
  if (!header || !article) return;

  const oldBar = app.querySelector('.dnEditorBar');
  if (oldBar) oldBar.remove();

  if ((domainSubView === 'dns-form' || domainSubView === 'dns-preview') && dnsFormState) {
    const s = dnsFormState;
    const isPreview = domainSubView === 'dns-preview';
    const closeSvg = '<svg aria-hidden="true" viewBox="0 0 24 24"><path d="M6 6l12 12M18 6 6 18"/></svg>';
    const backSvg = '<svg aria-hidden="true" viewBox="0 0 24 24"><path d="m15 6-6 6 6 6"/></svg>';
    const titleText = isPreview
      ? '核对变更'
      : (s.mode === 'create' ? '添加记录' : (s.mode === 'replace' ? '替换记录' : '编辑记录'));
    const ctxText = isPreview && s.pendingRecord
      ? (s.pendingRecord.host === '@' ? 'example.com' : s.pendingRecord.host + '.example.com') + ' · ' + s.pendingRecord.type
      : editorContextLine(s);

    header.innerHTML = `<div class="dnEdTop">
      <button type="button" class="dnEdClose" aria-label="${isPreview ? '返回编辑' : '关闭编辑器'}" onclick="${isPreview ? 'backToDnsForm()' : 'cancelDnsForm()'}">${isPreview ? backSvg : closeSvg}</button>
      <div class="dnEdHeadText">
        <h2>${escHtml(titleText)}</h2>
        <p class="dnEdCtx">${escHtml(ctxText)}</p>
      </div>
      ${isPreview ? '<button type="button" class="dnEdTopAction" onclick="cancelDnsForm()">取消</button>' : ''}
    </div>`;

    if (!isPreview) hydrateDnsEditorInputs();

    const ctaText = isPreview
      ? (s.mode === 'create' ? '确认添加' : (s.mode === 'replace' ? '确认替换' : '确认保存'))
      : '核对变更';
    const bar = document.createElement('div');
    bar.className = 'dnEditorBar';
    bar.innerHTML = `<button type="button" class="dnBtnPrimary" onclick="${isPreview ? 'commitDnsDraft()' : 'previewDnsDraft()'}">${escHtml(ctaText)}</button>`;
    app.append(bar);
    domainLastRoute = routeId;
    return;
  }

  const source = history.state?.navSource;
  const parent = source && [...ids, ...Object.keys(title)].includes(source) ? source : 'domains';
  const backHref = domainSubView ? '#' + routeId : '#' + parent;
  const backText = domainSubView ? '‹　example.com' : '‹　' + (parent === 'home' ? '总览' : title[parent]);
  const statusPill = sc.hasZone
    ? '<span class="dnStatusPill">已激活</span>'
    : (sc.zoneDenied
      ? '<span class="dnStatusPill is-lock">DNS 需授权</span>'
      : '<span class="dnStatusPill is-muted">未托管 DNS</span>');

  header.innerHTML = `<div class="top"><a class="back" href="${backHref}">${backText}</a></div>
    <div class="dnTitleRow">
      <h2>example.com</h2>
      <span class="dnActivity${domainBusy?' busy':''}" role="status" aria-live="polite" aria-label="${domainBusy?domainBusyLabel:''}"></span>
      ${statusPill}
    </div>`;

  if (domainSubView === 'all-dns') {
    const input = q('#dn-dns-filter');
    if (input) input.value = domainDnsFilter;
  }

  const routeChanged = domainLastRoute !== routeId;
  domainLastRoute = routeId;

  if (!preserveScroll && !domainSubView && routeId === 'renew' && routeChanged) {
    requestAnimationFrame(()=>{
      const regEl = q('#rn-registrar');
      const box = app.querySelector('article');
      if (regEl && box) {
        const delta = regEl.getBoundingClientRect().top - box.getBoundingClientRect().top;
        box.scrollTop = Math.max(0, box.scrollTop + delta - 10);
      }
    });
  }
}

function refreshDomainDetail(preserveScroll = true){
  const id = curr();
  if (id !== 'zone' && id !== 'renew') return;
  const article = app.querySelector('article');
  const prevScroll = article ? article.scrollTop : 0;
  article.innerHTML = domainDetail(id === 'renew' ? 'registrar' : 'dns');
  mountDomainDetail(id, preserveScroll);
  if (preserveScroll && article) article.scrollTop = prevScroll;
}

function refreshDomainDetailAfterDnsEdit(){
  const rec = dnsRecords.find(r => r.id === 'rec-1');
  if (rec && rec.type === 'A') rec.target = ip;
  domainOpenRecords.add('rec-1');
  refreshDomainDetail(true);
}

function resetSampleDnsRecords(){
  dnsRecords = defaultDnsRecords();
  domainOpenRecords = new Set();
  domainDnsFilter = '';
  refreshDomainDetail(true);
  toast('已恢复示例 DNS 记录');
}

function dnsTargetMeta(type){
  switch (type) {
    case 'A': return {label:'IPv4 地址', placeholder:'192.0.2.10'};
    case 'AAAA': return {label:'IPv6 地址', placeholder:'2001:db8::1'};
    case 'CNAME': return {label:'目标域名', placeholder:'target.example.net'};
    case 'TXT': return {label:'文本内容', placeholder:'v=spf1 include:_spf.mx.cloudflare.net ~all'};
    case 'MX': return {label:'邮件服务器', placeholder:'mail.example.com'};
    default: return {label:'目标', placeholder:''};
  }
}

const DNS_TTL_OPTIONS = [
  ['1', '自动'],
  ['60', '1 分钟'],
  ['300', '5 分钟'],
  ['3600', '1 小时'],
  ['custom', '自定义'],
];

function initDnsFormState(mode, recordId, returnView){
  const existing = recordId ? dnsRecords.find(r => r.id === recordId) : null;
  if (mode !== 'create' && !existing) return false;
  const baseType = existing ? existing.type : 'A';
  const ttlVal = existing ? existing.ttl : 1;
  const preset = DNS_TTL_PRESETS.includes(String(ttlVal)) ? String(ttlVal) : 'custom';
  dnsFormReturnView = returnView;
  dnsFormState = {
    mode,
    recordId: existing ? existing.id : null,
    type: baseType,
    host: existing ? existing.host : '',
    target: existing ? existing.target : '',
    proxied: existing ? (DNS_PROXY_TYPES.has(existing.type) && existing.proxied) : true,
    ttlPreset: preset,
    ttlCustom: preset === 'custom' ? String(ttlVal) : '120',
    priority: existing && existing.priority !== null && existing.priority !== undefined ? String(existing.priority) : (baseType === 'MX' ? '10' : ''),
    error: '',
    pendingRecord: null
  };
  domainSubView = 'dns-form';
  return true;
}

function openDnsForm(mode, recordId){
  const sc = domainScenario();
  if (!sc.hasZone || !sc.dnsWritable) return;
  const prev = (domainSubView === 'all-dns') ? 'all-dns' : null;
  if (!initDnsFormState(mode, recordId, prev)) return;
  refreshDomainDetail(false);
  const article = app.querySelector('article');
  if (article) article.scrollTop = 0;
}

function syncDnsDraftFromInputs(){
  if (!dnsFormState) return;
  const h = q('#dnf-host'); if (h) dnsFormState.host = h.value;
  const t = q('#dnf-target'); if (t) dnsFormState.target = t.value;
  const p = q('#dnf-priority'); if (p) dnsFormState.priority = p.value;
  const tc = q('#dnf-ttl-custom'); if (tc) dnsFormState.ttlCustom = tc.value;
}

function hydrateDnsEditorInputs(){
  const s = dnsFormState;
  if (!s) return;
  const h = q('#dnf-host'); if (h) h.value = s.host;
  const t = q('#dnf-target'); if (t) t.value = s.target;
  const p = q('#dnf-priority'); if (p) p.value = s.priority;
  const tc = q('#dnf-ttl-custom'); if (tc) tc.value = s.ttlCustom;
}

function switchDnsFormType(nextType){
  if (!dnsFormState || !DNS_QUICK_TYPES.includes(nextType)) return;
  if (dnsFormState.mode === 'patch' || dnsFormState.type === nextType) return;
  syncDnsDraftFromInputs();
  dnsFormState.type = nextType;
  dnsFormState.target = '';
  dnsFormState.priority = nextType === 'MX' ? '10' : '';
  dnsFormState.proxied = DNS_PROXY_TYPES.has(nextType) ? (nextType !== 'CNAME' ? dnsFormState.proxied : false) : false;
  dnsFormState.error = '';
  refreshDomainDetail(true);
}

function switchDnsFormToReplace(){
  if (!dnsFormState || dnsFormState.mode !== 'patch') return;
  syncDnsDraftFromInputs();
  dnsFormState.mode = 'replace';
  dnsFormState.error = '';
  refreshDomainDetail(false);
  const article = app.querySelector('article');
  if (article) article.scrollTop = 0;
}

function toggleDnsFormProxy(){
  if (!dnsFormState || !DNS_PROXY_TYPES.has(dnsFormState.type)) return;
  syncDnsDraftFromInputs();
  dnsFormState.proxied = !dnsFormState.proxied;
  dnsFormState.error = '';
  refreshDomainDetail(true);
  const sw = q('#dnf-proxied');
  if (sw) sw.focus();
}

function selectDnsFormTtl(val){
  if (!dnsFormState) return;
  syncDnsDraftFromInputs();
  dnsFormState.ttlPreset = val;
  dnsFormState.error = '';
  refreshDomainDetail(true);
  if (val === 'custom') {
    const customInput = q('#dnf-ttl-custom');
    if (customInput) customInput.focus();
  } else {
    const btn = q('[data-ttl="'+val+'"]');
    if (btn) btn.focus();
  }
}

function renderTtlPicker(s){
  return `<div class="dnTtlPicker">
    <span class="dnTtlPickerLabel">TTL</span>
    <div class="dnTtlChips" role="radiogroup" aria-label="TTL">
      ${DNS_TTL_OPTIONS.map(([val, lbl]) => `<button type="button" class="dnTtlChip${s.ttlPreset===val?' is-selected':''}" data-ttl="${val}" role="radio" aria-checked="${s.ttlPreset===val}" onclick="selectDnsFormTtl('${val}')">${lbl}</button>`).join('')}
    </div>
    ${s.ttlPreset === 'custom'
      ? '<div class="dnTtlCustomWrap"><input id="dnf-ttl-custom" inputmode="numeric" autocomplete="off" aria-label="自定义 TTL 秒数" placeholder="输入 60–86400 秒"></div>'
      : ''}
  </div>`;
}

function renderDnsEditorBody(){
  const s = dnsFormState;
  if (!s) return '';
  const meta = dnsTargetMeta(s.type);
  const canProxy = DNS_PROXY_TYPES.has(s.type);
  const effectiveProxied = canProxy && s.proxied;

  const typeSection = s.mode === 'patch'
    ? ''
    : `<div class="dnEdCard">
        <div class="dnEdField">
          <label>记录类型</label>
          <div class="dnTypeChips" role="radiogroup" aria-label="记录类型">
            ${DNS_QUICK_TYPES.map(t => `<button type="button" class="dnTypeChip${t===s.type?' is-selected':''}" role="radio" aria-checked="${t===s.type}" onclick="switchDnsFormType('${t}')">${t}</button>`).join('')}
          </div>
          ${s.mode === 'replace'
            ? '<p class="dnEdWarnLine">完整替换会覆盖整条记录，未填项将恢复默认。</p>'
            : '<p class="dnEdSubHint">支持常用 5 类，其他类型请前往 Cloudflare 官方控制台。</p>'}
        </div>
      </div>`;

  const targetInput = s.type === 'TXT'
    ? `<textarea id="dnf-target" rows="3" placeholder="${escHtml(meta.placeholder)}"></textarea>`
    : `<input id="dnf-target" class="is-mono" autocomplete="off" autocapitalize="none" spellcheck="false" placeholder="${escHtml(meta.placeholder)}">`;

  const priorityField = s.type === 'MX'
    ? `<div class="dnEdField">
        <label for="dnf-priority">MX 优先级</label>
        <input id="dnf-priority" inputmode="numeric" autocomplete="off" placeholder="0–65535，例如 10">
      </div>`
    : '';

  const deliveryCard = canProxy
    ? `<div class="dnEdCard">
        <div class="dnSwitchRow">
          <div class="dnSwitchText">
            <b id="dnf-proxy-lbl">Cloudflare 代理</b>
            <small>${effectiveProxied ? '流量经 Cloudflare 代理' : '仅 DNS 直连解析'}</small>
          </div>
          <button type="button" role="switch" id="dnf-proxied" class="dnSwitch" aria-checked="${effectiveProxied}" aria-labelledby="dnf-proxy-lbl" onclick="toggleDnsFormProxy()"><span></span></button>
        </div>
        ${effectiveProxied
          ? '<div class="dnTtlAutoRow"><span>TTL</span><strong>自动</strong></div>'
          : renderTtlPicker(s)}
      </div>`
    : `<div class="dnEdCard">
        ${renderTtlPicker(s)}
        <div class="dnProxyFootnote">仅 DNS 解析（${escHtml(s.type)} 不支持代理）</div>
      </div>`;

  const replaceEscape = s.mode === 'patch'
    ? `<button type="button" class="dnReplaceLink" onclick="switchDnsFormToReplace()">
        <b>更换记录类型</b>
        <small>需改用完整替换，将覆盖整条记录并重置未填项 ›</small>
      </button>`
    : '';

  return `<div class="dnEditor">
    ${typeSection}
    <div class="dnEdCard">
      <div class="dnEdField">
        <label for="dnf-host">主机名</label>
        <input id="dnf-host" autocomplete="off" autocapitalize="none" spellcheck="false" placeholder="@ 表示根域名，或填 www / api">
      </div>
      <div class="dnEdField">
        <label for="dnf-target">${escHtml(meta.label)}</label>
        ${targetInput}
      </div>
      ${priorityField}
    </div>
    ${deliveryCard}
    ${replaceEscape}
    ${s.error ? `<div class="dnFormErr" id="dnf-error" role="alert">${escHtml(s.error)}</div>` : ''}
  </div>`;
}

function renderDnsPreviewBody(){
  const s = dnsFormState;
  if (!s || !s.pendingRecord) return '';
  const existing = s.recordId ? dnsRecords.find(r => r.id === s.recordId) : null;
  const noteText = s.mode === 'create'
    ? '将在 example.com 新增这条记录（仅本地示例，不发云请求）。'
    : (s.mode === 'replace'
      ? '完整替换会覆盖整条记录，未填项将恢复默认值。'
      : '仅更新下方有变动的字段，其余保持原值。');
  return `<div class="dnEditor">
    <div class="dnEdCard">${buildDiffRows(s.mode, existing, s.pendingRecord)}</div>
    <p class="dnFootNote">${escHtml(noteText)}</p>
  </div>`;
}

function isValidIpv4(v){
  return /^(\d{1,3}\.){3}\d{1,3}$/.test(v) && v.split('.').every(n => Number(n) <= 255 && String(Number(n)) === n);
}

function isValidIpv6(v){
  if (!v || !/^[0-9a-fA-F:]+$/.test(v) || v.includes(':::')) return false;
  const parts = v.split('::');
  if (parts.length > 2) return false;
  const left = parts[0] ? parts[0].split(':') : [];
  const right = parts[1] ? parts[1].split(':') : [];
  const all = [...left, ...right];
  if (all.some(g => !/^[0-9a-fA-F]{1,4}$/.test(g))) return false;
  return parts.length === 2 ? all.length < 8 : all.length === 8;
}

function isValidDnsHostname(v){
  if (!v || v.length > 253 || /^https?:\/\//i.test(v) || /\s/.test(v)) return false;
  const cleaned = v.replace(/\.$/, '');
  if (!cleaned.includes('.')) return false;
  return cleaned.split('.').every(lbl => /^[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$/.test(lbl));
}

function isValidOwnerHost(raw){
  const t = raw.trim().replace(/\.$/, '');
  if (!t || /\s/.test(t)) return false;
  if (t === '@' || t.toLowerCase() === 'example.com') return true;
  if (t.length > 253) return false;
  return t.split('.').every(lbl => lbl === '*' || /^[a-zA-Z0-9_](?:[a-zA-Z0-9_-]{0,61}[a-zA-Z0-9_])?$/.test(lbl));
}

function validateDnsDraft(s, existing){
  if (!isValidOwnerHost(s.host)) return {error:'请输入有效主机名（@ 表示根域名，或填如 www、api、_dmarc 等不含空格的名称）。'};
  const host = normalizeDnsHost(s.host);
  const rawTarget = s.type === 'TXT' ? s.target : s.target.trim();
  if (s.type === 'TXT') {
    if (!rawTarget.trim()) return {error:'请填写 TXT 文本内容。'};
  } else if (s.type === 'A') {
    if (!isValidIpv4(rawTarget)) return {error:'请输入有效的 IPv4 地址，例如 192.0.2.10。'};
  } else if (s.type === 'AAAA') {
    if (!isValidIpv6(rawTarget)) return {error:'请输入有效的 IPv6 地址，例如 2001:db8::1。'};
  } else if (s.type === 'CNAME') {
    if (!isValidDnsHostname(rawTarget)) return {error:'请输入有效的目标域名，例如 target.example.net（不要包含 https://）。'};
  } else if (s.type === 'MX') {
    if (!isValidDnsHostname(rawTarget)) return {error:'请输入有效的邮件服务器域名，例如 mail.example.com。'};
  }

  let priority = null;
  if (s.type === 'MX') {
    const pText = String(s.priority || '').trim();
    if (!/^\d+$/.test(pText)) return {error:'请输入 0–65535 之间的整数作为 MX 优先级。'};
    const pNum = Number(pText);
    if (pNum < 0 || pNum > 65535) return {error:'MX 优先级需在 0–65535 之间。'};
    priority = pNum;
  }

  const proxied = DNS_PROXY_TYPES.has(s.type) && Boolean(s.proxied);
  let ttl = 1;
  if (!proxied) {
    if (s.ttlPreset === 'custom') {
      const cText = String(s.ttlCustom || '').trim();
      if (!/^\d+$/.test(cText)) return {error:'自定义 TTL 请输入 60–86400 之间的整数（秒）。'};
      const cNum = Number(cText);
      if (cNum < 60 || cNum > 86400) return {error:'自定义 TTL 需在 60–86400 秒之间。'};
      ttl = cNum;
    } else {
      ttl = Number(s.ttlPreset) || 1;
    }
  }

  const next = {
    id: existing ? existing.id : 'rec-' + (dnsNextSeq++),
    host,
    type: s.type,
    target: s.type === 'TXT' ? rawTarget : rawTarget.replace(/\.$/, ''),
    proxied,
    ttl,
    priority,
  };

  if (s.mode === 'patch' && existing) {
    const unchanged = existing.host === next.host &&
      existing.target === next.target &&
      existing.proxied === next.proxied &&
      existing.ttl === next.ttl &&
      existing.priority === next.priority;
    if (unchanged) return {error:'未检测到任何改动，请修改至少一项后再核对。'};
  }
  return {record: next};
}

function buildDiffRows(mode, before, after){
  const a = enrichRecord(after);
  if (mode === 'create' || !before) {
    const rows = [
      ['记录类型', a.type],
      ['主机名', a.fullHost],
      ['目标', a.target],
      ['代理状态', a.proxyLabel],
      ['TTL', a.ttlLabel],
    ];
    if (a.priority !== null) rows.push(['MX 优先级', String(a.priority)]);
    return rows.map(([k, v]) => `<div class="dnDiffRow"><small>${escHtml(k)}</small><div class="dnDiffVal">${escHtml(v)}</div></div>`).join('');
  }
  const b = enrichRecord(before);
  const fields = [
    ['记录类型', b.type, a.type],
    ['主机名', b.fullHost, a.fullHost],
    ['目标', b.target, a.target],
    ['代理状态', b.proxyLabel, a.proxyLabel],
    ['TTL', b.ttlLabel, a.ttlLabel],
  ];
  if (b.priority !== null || a.priority !== null) {
    fields.push(['MX 优先级', b.priority !== null ? String(b.priority) : '无', a.priority !== null ? String(a.priority) : '无']);
  }
  const changed = fields.filter(([, oldV, newV]) => oldV !== newV);
  const display = changed.length ? changed : fields;
  return display.map(([k, oldV, newV]) => `<div class="dnDiffRow">
    <small>${escHtml(k)}</small>
    <div class="dnDiffVal">${oldV !== newV ? `<span class="dnDiffOld">${escHtml(oldV)}</span>` : ''}${escHtml(newV)}</div>
  </div>`).join('');
}

function previewDnsDraft(){
  if (!dnsFormState) return;
  syncDnsDraftFromInputs();
  const existing = dnsFormState.recordId ? dnsRecords.find(r => r.id === dnsFormState.recordId) : null;
  const res = validateDnsDraft(dnsFormState, existing);
  if (res.error) {
    dnsFormState.error = res.error;
    refreshDomainDetail(true);
    const errEl = q('#dnf-error');
    if (errEl) errEl.scrollIntoView({block:'nearest'});
    return;
  }
  dnsFormState.error = '';
  dnsFormState.pendingRecord = res.record;
  domainSubView = 'dns-preview';
  refreshDomainDetail(false);
  const article = app.querySelector('article');
  if (article) article.scrollTop = 0;
}

function backToDnsForm(){
  if (!dnsFormState) return;
  domainSubView = 'dns-form';
  refreshDomainDetail(false);
  const article = app.querySelector('article');
  if (article) article.scrollTop = 0;
}

function commitDnsDraft(){
  if (!dnsFormState || !dnsFormState.pendingRecord) return;
  const rec = dnsFormState.pendingRecord;
  const mode = dnsFormState.mode;
  if (mode === 'create') {
    dnsRecords.push(rec);
  } else {
    const idx = dnsRecords.findIndex(r => r.id === rec.id);
    if (idx >= 0) dnsRecords[idx] = rec;
  }
  if (rec.id === 'rec-1' && rec.type === 'A') ip = rec.target;
  domainOpenRecords.add(rec.id);
  dnsFormState = null;
  domainSubView = dnsFormReturnView;
  dnsFormReturnView = null;
  refreshDomainDetail(false);
  toast(mode === 'create' ? '已添加示例 DNS 记录' : (mode === 'replace' ? '已替换示例 DNS 记录' : '已更新示例 DNS 记录'));
}

function cancelDnsForm(){
  dnsFormState = null;
  domainSubView = dnsFormReturnView;
  dnsFormReturnView = null;
  refreshDomainDetail(false);
}

function openDnsDelete(recordId){
  const sc = domainScenario();
  if (!sc.hasZone || !sc.dnsWritable) return;
  const existing = dnsRecords.find(r => r.id === recordId);
  if (!existing) return;
  const r = enrichRecord(existing);
  const safeId = escHtml(r.id);
  openSheet(`<h3>删除这条 DNS 记录？</h3>
    <p class="dnFormSub">对象：example.com 下的 ${escHtml(r.type)} 记录</p>
    <div class="dnPreviewBox">
      <div class="dnDiffRow"><small>主机名</small><div class="dnDiffVal">${escHtml(r.fullHost)}</div></div>
      <div class="dnDiffRow"><small>类型</small><div class="dnDiffVal">${escHtml(r.type)}</div></div>
      <div class="dnDiffRow"><small>当前目标</small><div class="dnDiffVal">${escHtml(r.target)}</div></div>
      ${r.priority !== null ? `<div class="dnDiffRow"><small>MX 优先级</small><div class="dnDiffVal">${escHtml(r.priority)}</div></div>` : ''}
    </div>
    <div class="dnWarnBox">
      <b>仅删除这条 DNS 记录，不会删除或注销域名 example.com。</b>
      <span>删除后，依赖该记录的网站访问、邮件投递或域名验证可能立即中断。</span>
    </div>
    <div class="dnSheetStack">
      <button type="button" class="dnBtnDanger" onclick="confirmDnsDelete('${safeId}')">确认删除此记录</button>
      <div class="dnSheetQuietRow"><button type="button" onclick="closeSheet()">取消</button></div>
    </div>`);
}

function confirmDnsDelete(recordId){
  const idx = dnsRecords.findIndex(r => r.id === recordId);
  if (idx < 0) { closeSheet(); return; }
  dnsRecords.splice(idx, 1);
  domainOpenRecords.delete(recordId);
  closeSheet();
  refreshDomainDetail(true);
  toast('已删除示例 DNS 记录（域名本身不受影响）');
}

function openDomainSubView(view){
  domainSubView = view;
  const id = curr();
  const article = app.querySelector('article');
  article.innerHTML = domainDetail(id === 'renew' ? 'registrar' : 'dns');
  mountDomainDetail(id, true);
  article.scrollTop = 0;
}

function closeDomainSubView(){
  if (!domainSubView) return false;
  if (domainSubView === 'dns-preview') { backToDnsForm(); return true; }
  if (domainSubView === 'dns-form') { cancelDnsForm(); return true; }
  domainSubView = null;
  refreshDomainDetail(false);
  const article = app.querySelector('article');
  if (article) article.scrollTop = 0;
  return true;
}

if (typeof document !== 'undefined') {
  document.addEventListener('keydown', e => {
    if (e.key !== 'Escape') return;
    if (typeof sheet !== 'undefined' && sheet && sheet.open) return;
    if (domainSubView === 'dns-preview') { e.preventDefault(); backToDnsForm(); }
    else if (domainSubView === 'dns-form') { e.preventDefault(); cancelDnsForm(); }
  });
}

function updateDomainDnsFilter(val){
  domainDnsFilter = val;
  const sc = domainScenario();
  if (!sc.hasZone || domainSubView !== 'all-dns') return;
  const qText = domainDnsFilter.trim().toLowerCase();
  const all = domainRecords();
  const list = qText
    ? all.filter(r => (r.host + ' ' + r.fullHost + ' ' + r.type + ' ' + r.target + ' ' + r.proxyLabel).toLowerCase().includes(qText))
    : all;
  const countEl = app.querySelector('.dnSubHeader .dnCount');
  if (countEl) countEl.textContent = list.length + ' / ' + all.length + ' 条';
  const box = q('#dn-all-list');
  if (box) box.innerHTML = renderAllDnsListContent(sc, all, list);
}

function clearDomainDnsFilter(){
  domainDnsFilter = '';
  const input = q('#dn-dns-filter');
  if (input) { input.value = ''; input.focus(); }
  updateDomainDnsFilter('');
}

function scrollToDnsSection(){
  const article = app.querySelector('article');
  if (!article) return;
  const reduced = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  article.scrollTo({top: 0, behavior: reduced ? 'auto' : 'smooth'});
  const regSec = q('#rn-registrar');
  if (regSec) regSec.classList.remove('is-focused');
}

function runDomainActivity(label, onDone){
  clearTimeout(domainBusyTimer);
  domainBusy = true;
  domainBusyLabel = label;
  refreshDomainDetail(true);
  domainBusyTimer = setTimeout(()=>{
    domainBusy = false;
    domainBusyLabel = '';
    if (curr() !== 'zone' && curr() !== 'renew') return;
    onDone();
    refreshDomainDetail(true);
  }, 650);
}

function cancelDomainActivity(){
  clearTimeout(domainBusyTimer);
  domainBusy = false;
  domainBusyLabel = '';
}

function simulateRenewal(){
  openSheet('<h3>前往 Cloudflare 官方控制台</h3><p>真实应用将在系统浏览器打开 Cloudflare 官方域名管理页完成付款。此处仅演示跳转与返回路径，不会扣款或模拟订单成功；返回后请点击「刷新到期日」核对结果。</p><div class="dnSheetStack"><button class="dnBtnPrimary" onclick="completeSimulatedReturn()">模拟官网付款并返回</button><div class="dnSheetQuietRow"><button onclick="simulateBrowserError()">预览：无法打开浏览器</button><button onclick="closeSheet()">取消</button></div></div>');
}

function completeSimulatedReturn(){
  renewedAtProvider = true;
  renewFeedback = {
    kind:'info',
    title:'已从官方控制台返回',
    body:'应用不会根据跳转判定续费成功，请点击「刷新到期日」核对最新日期。'
  };
  closeSheet();
  refreshDomainDetail(true);
}

function simulateBrowserError(){
  renewFeedback = {
    kind:'warn',
    title:'无法打开系统浏览器',
    body:'请手动访问 Cloudflare 官方控制台，进入 example.com 的域名管理页完成续费。',
    reopen:true
  };
  closeSheet();
  refreshDomainDetail(true);
}

function refreshExpiry(){
  if (domainBusy) return;
  runDomainActivity('正在核对到期日', ()=>{
    if (renewForceFail) {
      renewFeedback = {
        kind:'warn',
        title:'未能读取最新到期日',
        body:'网络或读取暂不可用，已保留上次显示的 ' + expiry() + '。',
        retryable:true
      };
      return;
    }
    domainCheckedAt = '刚刚';
    if (renewedAtProvider) {
      const wasRenewed = renewed;
      renewed = true;
      renewFeedback = {
        kind:'success',
        title: wasRenewed ? '到期日已确认' : '已读取新的到期日',
        body: wasRenewed
          ? '当前到期日为 2028-06-15，与上次核对一致。'
          : '2027-06-15 → 2028-06-15（来自示例同步结果）。',
        resettable:true
      };
    } else {
      renewFeedback = {
        kind:'neutral',
        title:'到期日未变化',
        body:'当前仍为 2027-06-15。如刚在官网付款，同步可能有短暂延迟，可稍后再核对。'
      };
    }
  });
}

function retryRefreshExpiry(){
  renewForceFail = false;
  refreshExpiry();
}

function dismissRenewFeedback(){
  renewFeedback = null;
  refreshDomainDetail(true);
}

function resetRenewDemo(){
  renewed = false;
  renewedAtProvider = false;
  domainCheckedAt = null;
  renewFeedback = null;
  refreshDomainDetail(true);
}

function retryDnsSection(){
  if (domainBusy) return;
  runDomainActivity('正在重新读取 DNS', ()=>{
    dnsRetryFeedback = '仍无 DNS 读取权限（示例），未将此域名判为空记录。';
  });
}

function retryRegistrarSection(){
  if (domainBusy) return;
  runDomainActivity('正在重新读取注册信息', ()=>{
    regRetryFeedback = '仍无已注册域名读取权限（示例），请检查 Token 权限后重试。';
  });
}

function renewDomain(){return domainDetail('registrar')}
function boughtDomain(){return candidates.find(c=>c.zone===curr())}
function firstDns(){
  const c=boughtDomain(), dnsAddress=addresses[c.zone];
  return sec('DNS 解析记录')+panel(row(dnsAddress?'www · A':'暂无记录',dnsAddress||c.name))+
    button(dnsAddress?'编辑示例记录':'添加 A 记录','chooseAddress()')+demoNote;
}
function chooseAddress(){
  const c=boughtDomain(), dnsAddress=addresses[c.zone];
  openSheet('<h3>www.'+c.name+'</h3><label for="first-ip">IPv4 地址</label><input id="first-ip" value="'+(dnsAddress||'192.0.2.10')+'"><div class="actions">'+cancel+button('核对记录','confirmAddress()')+'</div>');
}
function confirmAddress(){
  const field=q('#first-ip'), address=field.value.trim();
  if(!/^(\d{1,3}\.){3}\d{1,3}$/.test(address)||address.split('.').some(n=>Number(n)>255)){field.setCustomValidity('请输入有效 IPv4 地址');field.reportValidity();field.oninput=()=>field.setCustomValidity('');return}
  openSheet('<h3>确认 DNS 变更</h3>'+row('www.'+boughtDomain().name+' · A',address)+row('TTL · 代理','自动 · 仅 DNS')+'<div class="actions">'+cancel+button('确认保存',"addresses[curr()]='"+address+"';closeSheet();app.querySelector('article').innerHTML=firstDns()")+'</div>');
}
