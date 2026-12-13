package com.flarego.ui.management

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flarego.core.application.connection.ReadTarget
import com.flarego.ui.dns.*
import com.flarego.ui.zones.ZoneSettingsPanel
import com.flarego.ui.zones.ZoneSettingsPanelIntent
import com.flarego.core.model.ZoneSettingsTarget
import kotlinx.coroutines.flow.StateFlow

/** Only the visible lease contributes to the shared title indicator. */
@Composable
internal fun ManagementPanelPorts.isReading(
    module: ManagementPanelModule, context: ManagementPanelContext?, lease: ManagementPanelLease?,
): Boolean {
    if (context == null || lease?.context != context) return false
    val publication = when (module) {
        ManagementPanelModule.FILES -> files?.state?.collectAsState()?.value
        ManagementPanelModule.SCAN -> scan?.state?.collectAsState()?.value
        ManagementPanelModule.DNS_SETTINGS -> dnsSettings?.state?.collectAsState()?.value
        ManagementPanelModule.DNSSEC -> dnssec?.state?.collectAsState()?.value
        ManagementPanelModule.ZONE_SETTINGS -> zoneSettings?.state?.collectAsState()?.value
    } ?: return false
    if (publication.context != context || publication.lease !== lease) return false
    return when (val panel = publication.state) {
        is DnsFilesPanelState -> panel.loading
        is DnsScanPanelState -> panel.loading.isNotEmpty()
        is DnsZoneSettingsPanelState -> panel.loading
        is DnssecPanelState -> panel.loading
        is com.flarego.ui.zones.ZoneSettingsPanelState -> panel.loading
        else -> false
    }
}

/** Independent context; adapter owns leases and all runtime/platform behavior. */
@Composable
fun ManagementPanelHost(
    actualContext: ManagementPanelContext,
    module: ManagementPanelModule,
    ports: ManagementPanelPorts,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onBound: (ManagementPanelLease) -> Unit = {},
    onReadUpgrade: ((ReadTarget) -> Unit)? = null,
    openUniversalSsl: Boolean = false,
) {
    when(module) {
        ManagementPanelModule.FILES -> ports.files?.let { p ->
            BoundPanel(actualContext,module,p,p.state,p::bind,p::clear,ports.onRouteExit,onBack,onBound,modifier,
                { it.scope==actualContext.scope && it.epoch==actualContext.currentEpoch }) { s,l,admit ->
                DnsFilesPanel(actualContext.scope,actualContext.currentEpoch,s,{ if(admit())p.onIntent(l,it) })
            }
        } ?: Unavailable(module,onBack,modifier)
        ManagementPanelModule.SCAN -> ports.scan?.let { p ->
            BoundPanel(actualContext,module,p,p.state,p::bind,p::clear,ports.onRouteExit,onBack,onBound,modifier,
                { it.scope==actualContext.scope && it.epoch==actualContext.currentEpoch }) { s,l,admit ->
                DnsScanPanel(actualContext.scope,actualContext.currentEpoch,s,{ if(admit())p.onIntent(l,it) })
            }
        } ?: Unavailable(module,onBack,modifier)
        ManagementPanelModule.DNS_SETTINGS -> ports.dnsSettings?.let { p ->
            BoundPanel(actualContext,module,p,p.state,p::bind,p::clear,ports.onRouteExit,onBack,onBound,modifier,
                { it.scope==actualContext.scope && it.epoch==actualContext.currentEpoch }) { s,l,admit ->
                DnsZoneSettingsPanel(actualContext.scope,actualContext.currentEpoch,s,{ if(admit())p.onIntent(l,it) })
            }
        } ?: Unavailable(module,onBack,modifier)
        ManagementPanelModule.DNSSEC -> ports.dnssec?.let { p ->
            BoundPanel(actualContext,module,p,p.state,p::bind,p::clear,ports.onRouteExit,onBack,onBound,modifier,
                { it.scope==actualContext.scope }) { s,l,admit ->
                DnssecPanel(actualContext.scope,s,{ if(admit())p.onIntent(l,it) })
            }
        } ?: Unavailable(module,onBack,modifier)
        ManagementPanelModule.ZONE_SETTINGS -> ports.zoneSettings?.let { p ->
            BoundPanel(actualContext,module,p,p.state,p::bind,p::clear,ports.onRouteExit,onBack,onBound,modifier,
                { it.scope==actualContext.scope }) { s,l,admit ->
                LaunchedEffect(l, openUniversalSsl) {
                    if (openUniversalSsl && admit() && s.target != ZoneSettingsTarget.UniversalSsl)
                        p.onIntent(l, ZoneSettingsPanelIntent.Select(actualContext.scope, ZoneSettingsTarget.UniversalSsl))
                }
                ZoneSettingsPanel(actualContext.scope,s,{ if(admit())p.onIntent(l,it) },
                    onReadUpgrade=onReadUpgrade?.let { upgrade -> { target -> if(admit())upgrade(target) } })
            }
        } ?: Unavailable(module,onBack,modifier)
    }
}

/** Only presentation lifetime is shared here. No authority, payload or app execution lives in this helper. */
@Composable
private fun <S> BoundPanel(
    context:ManagementPanelContext,module:ManagementPanelModule,port:Any,
    state:StateFlow<PanelPublication<S>>,bind:(ManagementPanelContext)->ManagementPanelLease?,
    clear:(ManagementPanelLease)->Unit,onRouteExit:(ManagementPanelLease)->Unit,onBack:()->Unit,onBound:(ManagementPanelLease)->Unit,
    modifier:Modifier,validState:(S)->Boolean,
    content:@Composable (S,ManagementPanelLease,()->Boolean)->Unit,
) {
    var lease by remember(port,context,module) { mutableStateOf<ManagementPanelLease?>(null) }
    var mounted by remember(port,context,module) { mutableStateOf(false) }
    val publication by state.collectAsState()
    val latestContext by rememberUpdatedState(context)
    val latestPublication by rememberUpdatedState(publication)
    val latestValidState by rememberUpdatedState(validState)
    val latestBound by rememberUpdatedState(onBound)
    val keyboard=LocalSoftwareKeyboardController.current
    val focus=LocalFocusManager.current
    DisposableEffect(port,context,module) {
        val ownedLease=bind(context)
        lease=ownedLease;mounted=true
        if(ownedLease!=null) latestBound(ownedLease)
        onDispose {
            mounted=false
            // Never read a latest lease or publication here: a newer host may already be bound.
            if(ownedLease!=null) clear(ownedLease)
        }
    }
    fun matches(l:ManagementPanelLease?):Boolean = mounted && l!=null && l.context==latestContext &&
        latestPublication.context==latestContext && latestPublication.lease===l && latestValidState(latestPublication.state)
    Column(modifier.fillMaxSize().safeDrawingPadding().imePadding().testTag("management-host")) {
        Row(Modifier.fillMaxWidth()) {
            TextButton(onClick={ keyboard?.hide();focus.clearFocus();lease?.let { onRouteExit(it);clear(it) };onBack() },Modifier.testTag("management-back")) { Text("返回域名") }
            Text(module.title,Modifier.weight(1f).padding(top=12.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Box(Modifier.fillMaxWidth().weight(1f).testTag("management-body")) {
            val ownedLease=lease
            if(matches(ownedLease)) key(port,context,module,ownedLease) {
                content(publication.state,ownedLease!!,{ matches(ownedLease) })
            } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                Text("账号、域名或页面已变化，正在等待当前对象的读取。",Modifier.testTag("management-waiting"))
            }
        }
    }
}

@Composable
private fun Unavailable(module:ManagementPanelModule,onBack:()->Unit,modifier:Modifier) {
    Column(modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp).testTag("management-host")) {
        Text("${module.title}尚待接入当前账号。",Modifier.testTag("management-unavailable"))
        TextButton(onClick=onBack,modifier=Modifier.testTag("management-back")) { Text("返回域名") }
    }
}
