// Review fixtures only. Connection and update actions never read credentials or use the network.
const accountScenario = new URLSearchParams(location.search).get('account');
let accountNames = accountScenario === 'empty' ? [] : ['主账号'];
let newBuild = accountScenario === 'update', autoCheck = true, updateChannel = '正式版本';
let installedVersion = '1.4.0';
const accountGlyph = {
  settings: '<path d="M3 7h4m5 0h9M3 17h9m5 0h4"/><circle cx="9.5" cy="7" r="2.5"/><circle cx="14.5" cy="17" r="2.5"/>',
  cloud: '<path d="M3 16a4 4 0 0 1 4-4 6 6 0 0 1 11.7-1.6A3.8 3.8 0 0 1 20 17.8H4M3 21h16"/>',
  update: '<path d="M12 3v12m-5-5 5 5 5-5M4 16v4h16v-4"/>',
  history: '<circle cx="12" cy="12" r="8.5"/><path d="M12 7v5l3.5 2"/>'
};
function acIcon(name) { return '<i class="acIcon '+name+'"><svg viewBox="0 0 24 24" aria-hidden="true">'+accountGlyph[name]+'</svg></i>'; }
function accountsPage() {
  const linked = accountNames.length > 0;
  return `<section class="acPage"><div class="acHead"><h3>云账号</h3>${linked ? '<button onclick="connectPreview()">＋ 连接账号</button>' : ''}</div>
    <div class="acGroup">${linked ? accountNames.map((name,i) => `<button class="acRow" onclick="connectionPreview(${i})">${acIcon('cloud')}<span class="acName"><b>${name}</b><small>Cloudflare</small></span><span class="acLive">已连接</span><span class="acArrow">›</span></button>`).join('') : `<button class="acRow" onclick="connectPreview()">${acIcon('cloud')}<b>连接 Cloudflare</b><span class="acTail">未连接</span><span class="acArrow">›</span></button>`}</div>
    <div class="acHead"><h3>此设备</h3></div><div class="acGroup">
      <button class="acRow" onclick="runUpdatePreview()">${acIcon('update')}<b>应用更新</b><span class="acTail ${newBuild ? 'acAlert' : ''}">${newBuild ? '更新至 v1.4.1' : '检查更新'}</span></button>
      <button class="acRow" onclick="updateSettingsPreview()">${acIcon('settings')}<b>应用更新设置</b><span class="acTail">${updateChannel}</span><span class="acArrow">›</span></button>
      <button class="acRow" onclick="showJobs()">${acIcon('history')}<b>操作记录</b><span class="acArrow">›</span></button></div></section>`;
}
function refreshAccounts() { app.querySelector('article').innerHTML = accountsPage(); }
function connectPreview() {
  openSheet('<h3>连接 Cloudflare</h3><p>使用只读 API Token 连接账号。</p><p class="note">这里仅预览连接后的布局，不输入凭据。</p><div class="actions">'+cancel+button('模拟连接','addSampleAccount()')+'</div>');
}
let sampleSerial = 0;
function addSampleAccount() {
  accountNames.push(accountNames.includes(account) ? '示例账号 '+(++sampleSerial) : account);
  refreshAccounts(); closeSheet();
}
function connectionPreview(i) {
  openSheet('<h3>'+accountNames[i]+'</h3><p class="note">Cloudflare · 已连接</p>'+row('账号 ID','ab0123'+String(i).padStart(2,'0')+'…')+'<p>凭据仅保存在本机，由 Android Keystore 加密。权限以实际读取结果为准。</p><div class="actions"><button class="acDanger" onclick="disconnectPreview('+i+')">断开连接</button>'+button('完成','closeSheet()')+'</div>');
}
function disconnectPreview(i) {
  openSheet('<h3>断开「'+accountNames[i]+'」？</h3><p>仅移除此稿中的示例连接。</p><div class="actions">'+cancel+button('确认断开','removeSampleAccount('+i+')')+'</div>');
}
function removeSampleAccount(i) { accountNames.splice(i,1); refreshAccounts(); closeSheet(); }
function runUpdatePreview() {
  if (!newBuild) { toast('已是最新版本 · v'+installedVersion); return; }
  openSheet('<h3>安装 FlareGo 更新？</h3><p>v'+installedVersion+' → v1.4.1</p><p class="note">系统安装确认示意。实际更新会先下载并校验安装包；设计稿不会下载或安装。</p><details><summary>更新说明</summary><p>示例：修复连接状态显示。</p></details><div class="actions">'+cancel+button('模拟安装','finishUpdatePreview()')+'</div>');
}
function finishUpdatePreview() {
  installedVersion = '1.4.1'; newBuild = false;
  refreshAccounts(); closeSheet(); toast('示例已更新至 v'+installedVersion);
}
function updateSettingsPreview() {
  openSheet(`<h3>应用更新设置</h3>
    <label for="acChannel">更新通道</label><select id="acChannel" class="product" onchange="updateChannel=this.value;refreshAccounts();updateSettingsPreview()">
    ${['正式版本','最新提交'].map(v=>'<option '+(updateChannel===v?'selected':'')+'>'+v+'</option>').join('')}</select>
    ${updateChannel === '最新提交' ? '<p class="note">最新提交可能包含开发中的功能。</p>' : ''}
    <label class="acSwitch">自动检查更新<input type="checkbox" ${autoCheck?'checked':''} onchange="autoCheck=this.checked"></label>
    <div class="actions">${button('完成','closeSheet()')}</div>`);
}
