package com.flarego

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.flarego.core.application.AppController
import com.flarego.core.application.connection.ReadFeature
import com.flarego.core.application.connection.ReadTarget
import com.flarego.core.application.inventory.ProductContent
import com.flarego.core.application.inventory.ProductKey
import com.flarego.core.application.inventory.ProductLoadState
import com.flarego.core.demo.DemoSession
import com.flarego.core.model.*
import com.flarego.core.ports.MemoryStore
import com.flarego.core.ports.SessionFactory
import com.flarego.core.updates.*
import com.flarego.platform.AndroidUpdateStore
import com.flarego.ui.AccountsScreen
import com.flarego.ui.FlareGoApp
import com.flarego.ui.FlareGoTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Real Compose verification for the compact Accounts page; fixtures never contact cloud APIs. */
class AccountsPageUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class MemoryUpdateStore(initial: UpdatePreferences = UpdatePreferences()) : UpdateStore {
        var current: UpdatePreferences = initial
        override fun read(): UpdatePreferences = current
        override fun write(preferences: UpdatePreferences) { current = preferences }
    }

    private fun sampleUpdate(versionName: String = "v1.4.1", versionCode: Int = 200) = AppUpdate(
        channel = UpdateChannel.RELEASE,
        versionName = versionName,
        versionCode = versionCode,
        commitSha = "a".repeat(40),
        notes = "修复连接状态显示。",
        apk = ReleaseAsset(1L, "flarego-release.apk", 6L * 1024L * 1024L),
        sha256 = "0".repeat(64),
    )

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "accounts-design").also { it.mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test
    fun disconnectedStateIsSingleRowAndDeviceHasThreeRows() {
        val fakeToken = FakeTokenConnection()
        val service = object : UpdateService {
            override suspend fun check(channel: UpdateChannel): AppUpdate? = null
            override suspend fun download(update: AppUpdate, progress: (Float) -> Unit): String = error("unused")
        }
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                AppController(scope, SessionFactory { DemoSession(it) }, MemoryStore(), emptyList())
            }
            val updater = remember {
                UpdateController(scope, service, MemoryUpdateStore(), 100, "1.4.0", { 0L }, autoStart = false)
            }
            FlareGoApp(controller, {}, {}, updater = updater, tokenConnection = fakeToken)
        }
        compose.onNodeWithTag("nav-accounts").performClick()
        compose.onNodeWithText("云账号").assertIsDisplayed()
        compose.onNodeWithTag("accounts-connect").assertDoesNotExist()
        compose.onNodeWithTag("setup-connect").assertIsDisplayed()
        compose.onNodeWithText("连接 Cloudflare").assertIsDisplayed()
        compose.onNodeWithText("未连接").assertIsDisplayed()
        compose.onNodeWithText("此设备").assertIsDisplayed()
        compose.onNodeWithTag("check-update").assertIsDisplayed()
        compose.onNodeWithText("检查更新").assertIsDisplayed()
        compose.onNodeWithTag("update-settings-row").assertIsDisplayed()
        compose.onNodeWithText("正式版本").assertIsDisplayed()
        compose.onNodeWithTag("accounts-open-jobs").assertIsDisplayed()
        capture("accounts-disconnected")

        compose.onNodeWithTag("setup-connect").performClick()
        compose.onNodeWithTag("token-screen").assertIsDisplayed()
    }

    @Test
    fun connectedAccountDetailsAndSafeDisconnectConfirmation() {
        val mainAccount = Connection("acct-main", "主账号", "ab0123456789abcdef0123456789abcd")
        val disconnected = mutableListOf<Connection>()
        val service = object : UpdateService {
            override suspend fun check(channel: UpdateChannel): AppUpdate? = null
            override suspend fun download(update: AppUpdate, progress: (Float) -> Unit): String = error("unused")
        }
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                AppController(scope, SessionFactory { DemoSession(it) }, MemoryStore(), listOf(mainAccount))
            }
            val updater = remember {
                UpdateController(scope, service, MemoryUpdateStore(), 100, "1.4.0", { 0L }, autoStart = false)
            }
            FlareGoApp(
                controller = controller,
                disconnect = {
                    disconnected += it
                    controller.reloadConnections(emptyList())
                },
                openConsole = {},
                updater = updater,
                tokenConnection = FakeTokenConnection(),
            )
        }
        compose.onNodeWithTag("nav-accounts").performClick()
        compose.onNodeWithTag("accounts-connect").assertIsDisplayed()
        compose.onNodeWithTag("account-row-acct-main").assertIsDisplayed()
        compose.onNodeWithText("已连接").assertIsDisplayed()
        compose.onNodeWithText("断开连接").assertDoesNotExist()
        capture("accounts-connected")

        compose.onNodeWithTag("account-row-acct-main").performClick()
        compose.onNodeWithTag("account-detail-sheet").assertIsDisplayed()
        compose.onNodeWithText("ab012345…").assertIsDisplayed()
        compose.onNodeWithText("凭据仅保存在本机", substring = true).assertIsDisplayed()
        capture("accounts-detail-sheet")

        compose.onNodeWithTag("account-disconnect").performClick()
        compose.onNodeWithText("断开 主账号？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertTrue(disconnected.isEmpty()) }
        compose.onNodeWithTag("account-row-acct-main").assertIsDisplayed()

        compose.onNodeWithTag("account-row-acct-main").performClick()
        compose.onNodeWithTag("account-disconnect").performClick()
        compose.onNodeWithText("断开连接").performClick()
        compose.runOnIdle { assertEquals(listOf(mainAccount), disconnected) }
        compose.onNodeWithTag("setup-connect").assertIsDisplayed()
    }

    @Test
    fun demoLegacyAndMissingPermissionAccountsKeepHandling() {
        val demo = Connection("demo-1", "演示工作区", "demo-acct", demo = true)
        val legacy = Connection("legacy-1", "旧版账号", "11223344556677889900aabbccddeeff")
        val restricted = Connection("restricted-1", "受限账号", "ffeeddccbbaa00998877665544332211")
        val restrictedScope = AccountScope(restricted.id, restricted.accountId)
        val upgraded = mutableListOf<Set<ReadTarget>>()
        var reconnectClicks = 0
        val state = AppState(
            connections = listOf(restricted, legacy, demo),
            selected = restricted,
            products = mapOf(
                ProductKey.BILLING to ProductLoadState(
                    content = ProductContent.Billing(emptyList()),
                    next = null,
                    total = null,
                    loading = false,
                    error = CloudFailure(CloudFailureCode.PERMISSION_REQUIRED, "无权限"),
                    scope = restrictedScope,
                    credentialRevision = 1L,
                    observedAtMs = null,
                    allPagesLoaded = true,
                ),
            ),
        )
        compose.setContent {
            FlareGoTheme {
                Surface(Modifier.fillMaxSize()) {
                    AccountsScreen(
                        state = state,
                        connect = { reconnectClicks++ },
                        remove = {},
                        needsToken = { it.id == legacy.id },
                        upgrade = { upgraded += it },
                    )
                }
            }
        }
        compose.onNodeWithText("演示").assertIsDisplayed()
        compose.onNodeWithText("需要 Token").assertIsDisplayed()
        compose.onNodeWithTag("account-needs-token-legacy-1").assertIsDisplayed()
        compose.onNodeWithText("Cloudflare · 缺少部分读取权限").assertIsDisplayed()

        compose.onNodeWithTag("account-row-demo-1").performScrollTo().performClick()
        compose.onNodeWithText("演示账号没有云端凭据", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("account-disconnect").assertDoesNotExist()
        compose.onNodeWithTag("account-detail-done").performClick()

        compose.onNodeWithTag("account-row-legacy-1").performScrollTo().performClick()
        compose.onNodeWithTag("account-legacy-reconnect").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, reconnectClicks) }

        compose.onNodeWithTag("account-row-restricted-1").performScrollTo().performClick()
        compose.onNodeWithText("当前缺少读取权限：账单").assertIsDisplayed()
        compose.onNodeWithTag("account-permission-upgrade").performClick()
        compose.runOnIdle { assertEquals(listOf(setOf(ReadTarget(ReadFeature.BILLING))), upgraded) }
    }

    @Test
    fun appUpdateChecksAndSingleTapDownloadsWithoutExtraBusinessConfirmation() {
        var checkAttempts = 0
        var downloadAttempts = 0
        val downloadGate = CompletableDeferred<Unit>()
        val update = sampleUpdate("v1.4.1", 200)
        val service = object : UpdateService {
            override suspend fun check(channel: UpdateChannel): AppUpdate? {
                checkAttempts++
                if (checkAttempts == 1) throw IllegalStateException("offline")
                return update
            }
            override suspend fun download(update: AppUpdate, progress: (Float) -> Unit): String {
                downloadAttempts++
                progress(0.45f)
                if (downloadAttempts == 1) {
                    downloadGate.await()
                    throw IllegalStateException("checksum mismatch")
                }
                progress(1f)
                return "/tmp/verified.apk"
            }
        }
        lateinit var updaterRef: UpdateController
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                AppController(scope, SessionFactory { DemoSession(it) }, MemoryStore(), emptyList())
            }
            val updater = remember {
                UpdateController(scope, service, MemoryUpdateStore(), 100, "1.4.0", { 0L }, autoStart = false)
            }
            updaterRef = updater
            FlareGoApp(controller, {}, {}, updater = updater, tokenConnection = FakeTokenConnection())
        }
        compose.onNodeWithTag("nav-accounts").performClick()

        // First tap on unknown state checks and shows retryable error on failure.
        compose.onNodeWithTag("check-update").performClick()
        compose.waitUntil(5_000) { !updaterRef.state.value.busy }
        compose.onNodeWithText("重试检查").assertIsDisplayed()
        compose.onNodeWithTag("update-error-message").assertIsDisplayed()

        // Second tap retries check and discovers update.
        compose.onNodeWithTag("check-update").performClick()
        compose.waitUntil(5_000) { updaterRef.state.value.available != null }
        compose.onNodeWithText("更新至 v1.4.1").assertIsDisplayed()
        compose.onNodeWithText("MB", substring = true).assertDoesNotExist()
        val updateBounds = compose.onNodeWithTag("update-row-container").assertIsDisplayed().getUnclippedBoundsInRoot()
        val settingsBounds = compose.onNodeWithTag("update-settings-row").assertIsDisplayed().getUnclippedBoundsInRoot()
        val notesBounds = compose.onNodeWithTag("update-notes-button").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(
            "默认字号已知新版空闲态须与设置行保持单行等高",
            (settingsBounds.bottom - settingsBounds.top).value,
            (updateBounds.bottom - updateBounds.top).value,
            4f,
        )
        assertTrue(
            "更新说明图标须位于同一行内且不撑高常驻行",
            notesBounds.top.value >= updateBounds.top.value - 2f &&
                notesBounds.bottom.value <= updateBounds.bottom.value + 2f,
        )
        capture("accounts-update-available")

        // Release notes icon opens dialog without triggering download.
        compose.onNodeWithContentDescription("更新说明").assertIsDisplayed().performClick()
        compose.onNodeWithText("v1.4.1 · 6 MB").assertIsDisplayed()
        compose.onNodeWithText("修复连接状态显示。").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        assertEquals(0, downloadAttempts)

        // Single tap on known-update row directly invokes download (no business confirmation dialog).
        compose.onNodeWithTag("download-update").performClick()
        compose.waitUntil(5_000) { downloadAttempts == 1 && updaterRef.state.value.busy }
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithTag("update-progress").assertIsDisplayed()
        downloadGate.complete(Unit)

        // Download failure surfaces error & retry affordance.
        compose.waitUntil(5_000) { !updaterRef.state.value.busy }
        compose.onNodeWithText("重试更新").assertIsDisplayed()
        compose.onNodeWithTag("update-error-message").assertIsDisplayed()

        // Single tap retries download and requests system install.
        compose.onNodeWithTag("download-update").performClick()
        compose.waitUntil(5_000) { !updaterRef.state.value.busy && updaterRef.state.value.installRequested }
        assertEquals(2, downloadAttempts)
        assertEquals("/tmp/verified.apk", updaterRef.state.value.downloadedPath)
    }

    @Test
    fun updateSettingsContainsOnlyChannelAndAutoCheckAndPersists() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = AndroidUpdateStore(context)
        val original = store.read()
        store.write(UpdatePreferences(UpdateChannel.RELEASE, automatic = true, lastAttemptMillis = 0L))
        try {
            val service = object : UpdateService {
                override suspend fun check(channel: UpdateChannel): AppUpdate? = null
                override suspend fun download(update: AppUpdate, progress: (Float) -> Unit): String = error("unused")
            }
            compose.setContent {
                val scope = rememberCoroutineScope()
                val controller = remember {
                    AppController(scope, SessionFactory { DemoSession(it) }, MemoryStore(), emptyList())
                }
                val updater = remember {
                    UpdateController(scope, service, store, 100, "1.4.0", { 0L }, autoStart = false)
                }
                FlareGoApp(controller, {}, {}, updater = updater, tokenConnection = FakeTokenConnection())
            }
            compose.onNodeWithTag("nav-accounts").performClick()
            compose.onNodeWithTag("update-settings-row").performClick()
            compose.onNodeWithTag("update-settings-sheet").assertIsDisplayed()
            compose.onNodeWithTag("update-channel-release").assertIsDisplayed()
            compose.onNodeWithTag("update-channel-snapshot").assertIsDisplayed()
            compose.onNodeWithTag("update-auto-switch").assertIsDisplayed()
            compose.onAllNodes(isToggleable()).assertCountEquals(1)
            capture("accounts-update-settings")

            compose.onNodeWithTag("update-channel-snapshot").performClick()
            compose.onNodeWithText("最新提交可能包含开发中的功能。").assertIsDisplayed()
            compose.onNodeWithTag("update-auto-switch").performClick()
            compose.onNodeWithTag("update-settings-done").performClick()
            compose.onNodeWithTag("update-settings-sheet").assertDoesNotExist()
            compose.onNodeWithText("最新提交").assertIsDisplayed()

            val persisted = AndroidUpdateStore(context).read()
            assertEquals(UpdateChannel.SNAPSHOT, persisted.channel)
            assertFalse(persisted.automatic)
        } finally {
            store.write(original)
        }
    }

    @Test
    fun operationLogEntersRealJobsScreenAndReturnsToAccounts() {
        val mainAccount = Connection("acct-jobs", "主账号", "ab0123456789abcdef0123456789abcd")
        val task = OperationTask(
            id = "task-1",
            connectionId = mainAccount.id,
            scope = AccountScope(mainAccount.id, mainAccount.accountId),
            actionKey = "dns-update",
            resourceRef = null,
            requestFingerprint = "0".repeat(64),
            desiredHash = null,
            state = TaskState.SUCCEEDED,
            safeDetail = "示例：DNS 记录已更新",
            providerRequestId = null,
            pollPath = null,
            createdAtMs = 1L,
            updatedAtMs = 1L,
        )
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                AppController(scope, SessionFactory { DemoSession(it) }, MemoryStore(), listOf(mainAccount)).also {
                    it.publishTasks(listOf(task))
                }
            }
            FlareGoApp(controller, {}, {}, tokenConnection = FakeTokenConnection())
        }
        compose.onNodeWithTag("nav-accounts").performClick()
        compose.onNodeWithTag("accounts-open-jobs").performClick()
        compose.onNodeWithText("当前账号的最近 200 条本机操作").assertIsDisplayed()
        compose.onNodeWithTag("job-row-task-1").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("accounts-list").assertIsDisplayed()
        compose.onNodeWithTag("nav-accounts").assertIsSelected()

        // System back also returns directly to Accounts.
        compose.onNodeWithTag("accounts-open-jobs").performClick()
        compose.onNodeWithTag("job-row-task-1").assertIsDisplayed()
        Espresso.pressBack()
        compose.onNodeWithTag("accounts-list").assertIsDisplayed()
        compose.onNodeWithTag("nav-accounts").assertIsSelected()
    }

    @Test
    fun operationLogWorksWhenDisconnectedAndReturnsToAccounts() {
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                AppController(scope, SessionFactory { DemoSession(it) }, MemoryStore(), emptyList())
            }
            FlareGoApp(controller, {}, {}, tokenConnection = FakeTokenConnection())
        }
        compose.onNodeWithTag("nav-accounts").performClick()
        compose.onNodeWithTag("accounts-open-jobs").performClick()
        compose.onNodeWithText("暂无操作记录").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("setup-connect").assertIsDisplayed()
    }

    @Test
    fun darkModeAndNarrowLargeFontStayReadableWithoutOverflow() {
        val mainAccount = Connection("acct-dark", "主账号工作区", "ab0123456789abcdef0123456789abcd")
        val update = sampleUpdate("v1.4.1", 200)
        val service = object : UpdateService {
            override suspend fun check(channel: UpdateChannel): AppUpdate? = update
            override suspend fun download(update: AppUpdate, progress: (Float) -> Unit): String = error("unused")
        }
        val dark = mutableStateOf(true)
        val narrowLarge = mutableStateOf(false)
        lateinit var updaterRef: UpdateController
        compose.setContent {
            val scope = rememberCoroutineScope()
            val updater = remember {
                UpdateController(scope, service, MemoryUpdateStore(), 100, "1.4.0", { 0L }, autoStart = false)
            }
            updaterRef = updater
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, if (narrowLarge.value) 2f else 1f),
            ) {
                FlareGoTheme(darkTheme = dark.value) {
                    Surface(
                        modifier = if (narrowLarge.value) Modifier.width(320.dp).fillMaxHeight()
                        else Modifier.fillMaxSize(),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.background,
                    ) {
                        AccountsScreen(
                            state = AppState(listOf(mainAccount), mainAccount),
                            connect = {},
                            remove = {},
                            updater = updater,
                            openJobs = {},
                        )
                    }
                }
            }
        }
        compose.runOnIdle { updaterRef.check() }
        compose.waitUntil(5_000) { updaterRef.state.value.available != null }
        capture("accounts-dark")

        compose.runOnIdle { narrowLarge.value = true }
        compose.waitForIdle()
        listOf("云账号", "＋ 连接账号", "主账号工作区", "此设备", "应用更新", "应用更新设置", "操作记录").forEach { label ->
            val node = compose.onNodeWithText(label)
            node.performScrollTo().assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue("$label 不得水平截断", layouts.isNotEmpty() && layouts.none { it.didOverflowWidth })
        }
        compose.onNodeWithTag("update-notes-button").performScrollTo().assertIsDisplayed()
        capture("accounts-narrow-font2")
    }
}
