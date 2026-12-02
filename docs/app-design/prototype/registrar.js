// Review fixtures only: no network, payment or persistent state.
const candidates = [
  {name:'example.net', price:'10.11', zone:'newDns'},
  {name:'example.org', price:'9.48', zone:'orgDns'},
];
const orders = {}, addresses = {};
let keyword = '', submitted = '', renewed = false;
const demoNote = '<p class="hint">设计预览 · 示例账号，不会扣款或修改云端。</p>';
function domainDirectory(){
  const owned=candidates.filter(c=>orders[c.zone]==='done');
  const denied = new URLSearchParams(location.search).get('registrar') === 'denied';
  return sec('域名注册')+panel(jump('搜索与购买','查域名及价格','buy')+
    (denied ? ownedPermissionRow() : jump('example.com','到期日 '+expiry()+' · 续费','renew')))+
    sec('已托管 · DNS')+panel(jump('example.com','解析记录','zone')+
    owned.map(c=>jump(c.name,'解析记录',c.zone)).join(''))+demoNote;
}
// Only the registered-domain list is denied; the hosted-zone section is independent.
function ownedPermissionRow(){
  return `<button class="reg-owned-row" onclick="ownedPermissionDetails()"><b>已注册域名</b><span class="reg-lock"><svg aria-hidden="true" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><rect x="5" y="10" width="14" height="11" rx="3"/><path d="M8 10V7a4 4 0 0 1 8 0v3m-4 5v2"/></svg>需授权</span><span aria-hidden="true">›</span></button>`;
}
function ownedPermissionDetails(){
  openSheet('<h3>已注册域名</h3><p>当前 Token 无法读取这个账号的注册域名列表。</p><p class="note">请检查 Token 的读取权限和账号范围，调整后再重新读取。</p><p role="status" id="owned-retry"></p><div class="actions"><button class="quiet" onclick="closeSheet()">关闭</button>'+button('重新读取','retryOwnedPreview()')+'</div>');
}
function retryOwnedPreview(){
  q('#owned-retry').textContent='仍无读取权限（演示）';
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
function expiry(){return renewed?'2028-06-15':'2027-06-15'}
function renewDomain(){
  return sec('example.com')+panel(row('注册商','Cloudflare Registrar')+row('到期日',expiry()))+
    '<p>在官方控制台选择 example.com → Manage → Renew/Extend Domain，核对年限、费用后付款。</p>'+
    button('去 Cloudflare 续费 ↗','simulateRenewal()')+' '+button('刷新到期日','refreshExpiry()')+demoNote;
}
let renewedAtProvider=false;
function simulateRenewal(){
  openSheet('<h3>官方控制台 · 路径示意</h3><p>真实应用将打开 Cloudflare。在此仅模拟完成续费后返回，App 不会根据跳转判断续费成功。</p><div class="actions">'+cancel+button('模拟已付款并返回','renewedAtProvider=true;closeSheet()')+'</div>');
}
function refreshExpiry(){renewed=renewedAtProvider;render();toast(renewed?'已读取新的到期日':'到期日未变')}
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
