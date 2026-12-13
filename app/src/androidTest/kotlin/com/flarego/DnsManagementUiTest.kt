package com.flarego

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.flarego.core.application.dns.DnsChangePreview as Preview
import com.flarego.core.application.dns.DnsWriteMode
import com.flarego.core.application.dns.*
import com.flarego.core.application.zones.*
import com.flarego.core.application.management.CloudflareManagement
import com.flarego.core.application.AppController
import com.flarego.core.demo.DemoSession
import com.flarego.core.demo.demoConnections
import com.flarego.core.ports.*
import com.flarego.core.cloudflare.generated.DnsSchemas
import com.flarego.core.model.*
import com.flarego.ui.FlareGoTheme
import com.flarego.ui.FlareGoApp
import com.flarego.ui.dns.*
import kotlinx.serialization.json.*
import kotlinx.coroutines.flow.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Real leaf UI, fake callback boundary only: these tests do not claim API writes. */
class DnsManagementUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var latest = DnsFormDraft()
    private val previews = mutableListOf<DnsRecordInput>()
    private var confirmed = 0
    private var cancelled = 0
    private val target = DnsPreviewTarget("测试连接", "测试账号", "example.com", "record-fixture")
    private val pageScope = ZoneScope(AccountScope("page-connection", "page-account"), "page-zone")
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun form(initial: DnsFormDraft = DnsFormDraft(), fontScale: Float = 1f,
                     method: DnsWriteMethod = DnsWriteMethod.POST,
                     constraints: DnsConstraints = DnsConstraints()) {
        latest = initial
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                FlareGoTheme { Surface(Modifier.fillMaxSize()) {
                    var draft by remember { mutableStateOf(initial) }
                    var preview by remember { mutableStateOf<DnsRecordInput?>(null) }
                    if (preview == null) DnsRecordForm(draft, "example.com", {
                        latest = it; draft = it
                    }, { previews += it; preview = it }, { cancelled++ }, method = method, constraints = constraints)
                    else DnsChangePreview(Preview(DnsWriteMode.CREATE, preview!!.name, preview!!.fields.keys, emptyList()),
                        target, { confirmed++ }, { preview = null }, { cancelled++ })
                } }
            }
        }
    }

    private fun hideKeyboard() {
        compose.runOnIdle {
            android.view.inspector.WindowInspector.getGlobalWindowViews()
                .firstOrNull { it.hasWindowFocus() }
                ?.let { view ->
                    view.findFocus()?.clearFocus()
                    view.clearFocus()
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        view.windowInsetsController?.hide(android.view.WindowInsets.Type.ime())
                    }
                    view.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        ?.hideSoftInputFromWindow(view.windowToken, 0)
                }
        }
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            compose.waitUntil(5_000) {
                android.view.inspector.WindowInspector.getGlobalWindowViews().none {
                    it.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true
                }
            }
        }
        compose.waitForIdle()
    }
    private fun edit(tag: String, text: String) = compose.onNodeWithTag(tag)
        .performScrollTo().performTextReplacement(text)
    private fun click(tag: String) {
        hideKeyboard()
        val node = compose.onNodeWithTag(tag)
        if (tag != "dns-preview" && tag != "dns-form-cancel") node.performScrollTo()
        node.assertIsDisplayed().performClick()
    }
    private fun preview() = click("dns-preview")

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val folder = domainEvidenceDir() ?: File(instrumentation.targetContext.getExternalFilesDir(null),
            "task4-leaf-screenshots").apply { mkdirs() }
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun numericDoneDismissesFocusWithoutPreviewingOrSubmitting() {
        form(DnsFormDraft(type = "MX", fields = obj("""{"content":"mx.example.com","priority":10}""")))
        compose.onNodeWithTag("dns-priority").performScrollTo().performClick()
        screenshot("dns-numeric-keyboard")
        compose.onNodeWithTag("dns-priority").performImeAction()
        compose.onNodeWithTag("dns-priority").assertIsNotFocused()
        compose.runOnIdle { assertTrue(previews.isEmpty()); assertEquals(0, confirmed) }
    }

    @Test fun invalidNumericEditHasImmediateFieldFeedbackAndKeepsDraft() {
        form(DnsFormDraft(fields = obj("""{"content":"192.0.2.1"}""")))
        click("dns-ttl-custom")
        edit("dns-ttl", "not-a-number")
        compose.onNodeWithTag("dns-ttl").assert(
            SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Error))
        compose.runOnIdle {
            assertEquals("not-a-number", latest.edits["ttl"])
            assertTrue(previews.isEmpty())
        }
        screenshot("dns-numeric-invalid")
        edit("dns-ttl", "60")
        compose.onNodeWithTag("dns-ttl").assert(
            SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsProperties.Error))
        preview()
        compose.runOnIdle { assertEquals(60, previews.single().fields["ttl"]!!.jsonPrimitive.int) }
    }

    @Test fun nestedNumericErrorsUseReadableFieldNamesWithoutChangingDraftOrSubmitting() {
        form(DnsFormDraft(type = "SRV", name = "_sip._tcp"))
        edit("dns-data-port", "invalid")
        compose.onNodeWithText("端口请输入有效数字；不会自动转换为 0").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals("invalid", latest.edits["data.port"]); assertTrue(previews.isEmpty()) }
        screenshot("dns-port-error")
        preview()
        compose.onNodeWithTag("dns-form-error").assertIsDisplayed()
            .assertTextEquals("端口请输入有效数字；不会自动转换为 0")
        compose.runOnIdle { assertTrue(previews.isEmpty()) }
        edit("dns-data-port", "")
        compose.onNodeWithTag("dns-data-port").assert(
            SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsProperties.Error))
        compose.runOnIdle { assertEquals("", latest.edits["data.port"]); assertTrue(previews.isEmpty()) }
    }

    @Test fun all21TrustedTypesAndFiveQuickFormsRemainAvailable() {
        form()
        DnsSchemas.types.forEach { type -> compose.onNodeWithTag("dns-type-$type").assertExists() }
        val fixtures = mapOf("A" to "198.51.100.4", "AAAA" to "2001:db8::1",
            "CNAME" to "origin.example.com", "TXT" to "  quoted \"value\"\nline  ", "MX" to "mx.example.com")
        fixtures.forEach { (type, content) ->
            click("dns-type-$type")
            edit("dns-content", content)
            if (type == "MX") edit("dns-priority", "10")
            preview()
            compose.runOnIdle {
                assertEquals(type, previews.last().type)
                assertEquals(content, previews.last().fields["content"]!!.jsonPrimitive.content)
                assertEquals(0, confirmed)
            }
            click("dns-preview-back")
        }
    }

    @Test fun srvEditsStructuredFieldsAndOnlyExplicitConfirmInvokesCallback() {
        form()
        click("dns-type-SRV")
        edit("dns-name", "_sip._tcp")
        mapOf("priority" to "10", "weight" to "5", "port" to "443", "target" to "sip.example.com").forEach {
            (key, value) -> edit("dns-data-$key", value)
        }
        screenshot("srv-structured-fields")
        preview()
        compose.runOnIdle {
            assertEquals(obj("""{"priority":10,"weight":5,"port":443,"target":"sip.example.com"}"""), previews.single().fields["data"])
            assertEquals("_sip._tcp.example.com", previews.single().name)
            assertEquals(0, confirmed)
        }
        click("dns-preview-confirm")
        compose.runOnIdle { assertEquals(1, confirmed) }
    }

    @Test fun caaAndHttpsUseStructuredInputsAndClearOldPayload() {
        form()
        click("dns-type-CAA")
        edit("dns-data-flags", "0"); edit("dns-data-tag", "issue"); edit("dns-data-value", "letsencrypt.org")
        preview()
        compose.runOnIdle { assertEquals(0, previews.last().fields["data"]!!.jsonObject["flags"]!!.jsonPrimitive.int) }
        click("dns-preview-back")
        click("dns-type-HTTPS")
        compose.onNodeWithTag("dns-data-flags").assertDoesNotExist()
        edit("dns-data-priority", "1"); edit("dns-data-target", "."); edit("dns-data-value", "alpn=\"h3,h2\"")
        preview()
        compose.runOnIdle {
            val data = previews.last().fields["data"]!!.jsonObject
            assertEquals(setOf("priority", "target", "value"), data.keys)
            assertEquals("alpn=\"h3,h2\"", data["value"]!!.jsonPrimitive.content)
        }
    }

    @Test fun invalidNumberStaysVisibleAndNeverBecomesZero() {
        form(DnsFormDraft("SRV", "@", obj("""{"data":{"priority":10,"weight":5,"port":443,"target":"sip.example.com"}}""")))
        edit("dns-data-port", "oops")
        preview()
        compose.onNodeWithTag("dns-form-error").assertIsDisplayed()
        compose.onNodeWithTag("dns-data-port").performScrollTo().assertTextContains("oops")
        compose.runOnIdle { assertTrue(previews.isEmpty()); assertEquals("oops", latest.edits["data.port"]) }
        edit("dns-data-port", "65536"); preview()
        compose.runOnIdle { assertTrue(previews.isEmpty()) }
        edit("dns-data-port", "8443"); preview()
        compose.runOnIdle { assertEquals(8443, previews.single().fields["data"]!!.jsonObject["port"]!!.jsonPrimitive.int) }
    }

    @Test fun txtWhitespaceQuotesAndNewlinesSurvivePreviewBackAndCancel() {
        form(DnsFormDraft("TXT"))
        val text = "  \"verification value\"\nsecond line  \n"
        edit("dns-content", text); preview()
        compose.runOnIdle { assertEquals(text, previews.single().fields["content"]!!.jsonPrimitive.content) }
        click("dns-preview-back")
        compose.onNodeWithTag("dns-content").performScrollTo().assertTextContains(text)
        click("dns-form-cancel")
        compose.runOnIdle { assertEquals(0, confirmed); assertEquals(1, cancelled) }
    }

    @Test fun typeSwitchDiscardsSpecificFieldsEvenWithSameNames() {
        form(DnsFormDraft("MX", "mail", obj("""{"content":"mx.example.com","priority":10,"ttl":3600}""")))
        edit("dns-priority", "bad-number")
        click("dns-type-A")
        compose.onNodeWithTag("dns-priority").assertDoesNotExist()
        compose.onNodeWithTag("dns-content").performScrollTo().assertTextContains("")
        edit("dns-content", "198.51.100.5"); preview()
        compose.runOnIdle {
            assertEquals("mail.example.com", previews.single().name)
            assertFalse("priority" in previews.single().fields)
            assertEquals("198.51.100.5", previews.single().fields["content"]!!.jsonPrimitive.content)
        }
    }

    @Test fun futureTypeIsReadOnlyWithReasonAndNoPreview() {
        form(DnsFormDraft("FUTURE", "future.example.com", obj("""{"content":"opaque","future":{"x":1}}""")))
        compose.onNodeWithTag("dns-readonly-reason").performScrollTo().assertTextContains("仅支持查看", substring = true)
        compose.onNodeWithTag("dns-preview").assertIsNotEnabled()
        compose.onNodeWithTag("dns-content").assertDoesNotExist()
        click("dns-form-cancel")
        compose.runOnIdle { assertTrue(previews.isEmpty()); assertEquals(1, cancelled) }
    }

    @Test fun patchOmitsUntouchedFieldsAndDoesNotInventDefaults() {
        form(DnsFormDraft("SRV", "_sip._tcp", obj("""{"comment":"edited"}""")), method = DnsWriteMethod.PATCH)
        preview()
        compose.runOnIdle { assertEquals(obj("""{"comment":"edited"}"""), previews.single().fields) }
    }

    @Test fun ttlEntitlementAndProxyConstraintsAreRespected() {
        form(DnsFormDraft("A", "@", obj("""{"content":"198.51.100.4"}""")))
        click("dns-ttl-custom"); edit("dns-ttl", "30"); preview()
        compose.runOnIdle { assertTrue(previews.isEmpty()) }
        compose.onNodeWithTag("dns-form-error", useUnmergedTree = true).assertIsDisplayed().assertTextContains("60", substring = true)
        edit("dns-ttl", "3600"); click("dns-proxied")
        compose.onNodeWithTag("dns-ttl").assertDoesNotExist()
        compose.onNodeWithText("TTL 自动").performScrollTo().assertIsDisplayed()
        click("dns-proxied")
        compose.onNodeWithTag("dns-ttl").assertTextContains("3600")
        click("dns-proxied"); preview()
        compose.runOnIdle { assertEquals(1, previews.single().fields["ttl"]!!.jsonPrimitive.int) }
    }

    @Test fun customTtlOnlyShowsTheActiveRangeOrItsInputError() {
        form(DnsFormDraft(fields = obj("""{"content":"192.0.2.2"}""")), constraints = DnsConstraints(120, 8000))
        click("dns-ttl-custom")
        edit("dns-ttl", "7201")
        compose.onNodeWithText("允许值：1", substring = true).assertDoesNotExist()
        compose.onAllNodesWithText("120–8000", substring = true, useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithTag("dns-ttl").assertTextContains("120–8000", substring = true)
        edit("dns-ttl", "bad")
        compose.onNodeWithText("120–8000", substring = true).assertDoesNotExist()
        compose.onNodeWithText("请输入有效数字", substring = true).assertExists()
        edit("dns-ttl", "7201"); preview()
        compose.runOnIdle { assertEquals(7201, previews.single().fields["ttl"]!!.jsonPrimitive.int) }
    }

    @Test fun advancedPatchKeepsExistingValuesAndOnlySendsEditedLeavesAfterFolding() {
        val port = pagePort("A")
        val row = port.state.value.rows.single().copy(name = "www.example.com", content = "192.0.2.10",
            fields = obj("""{"content":"192.0.2.10","ttl":3600,"proxied":false,"settings":{"ipv4_only":true},"tags":["team:dns"],"comment":"keep"}"""))
        port.mutable.value = port.state.value.copy(rows = listOf(row), detail = row)
        installPage(port)
        click("dns-detail-patch")
        compose.onNodeWithTag("dns-settings-ipv4_only").assertDoesNotExist()
        compose.onNodeWithTag("dns-tags").assertDoesNotExist()
        compose.onNodeWithTag("dns-content").assertTextContains("192.0.2.10")
        click("dns-advanced")
        compose.onNodeWithTag("dns-settings-ipv4_only").assertIsOn().assertTextContains("仅 IPv4")
        compose.onNodeWithTag("dns-tags").assertTextContains("标签").assertTextContains("""["team:dns"]""")
        compose.onNodeWithTag("dns-comment").assertTextContains("keep")
        click("dns-settings-ipv4_only")
        edit("dns-tags", """["team:new"]""")
        click("dns-advanced")
        compose.onNodeWithTag("dns-tags").assertDoesNotExist()
        preview()
        compose.runOnIdle {
            val sent = port.intents.filterIsInstance<DnsIntent.Preview>().single()
            assertEquals(obj("""{"settings":{"ipv4_only":false},"tags":["team:new"]}"""), sent.input!!.fields)
            assertTrue(port.intents.none { it is DnsIntent.Confirm })
        }
        compose.onNodeWithText("仅 IPv4").assertExists()
        compose.onNodeWithText("变更后：\n关闭").assertExists()
        click("dns-preview-back")
        click("dns-advanced")
        compose.onNodeWithTag("dns-settings-ipv4_only").assertIsOff()
        compose.onNodeWithTag("dns-tags").assertTextContains("""["team:new"]""")
    }

    @Test fun dnsOnlyPresetsAndCustomTtlPreserveNonPresetSeconds() {
        form(DnsFormDraft("A", "www", obj("""{"content":"192.0.2.2","ttl":7200,"proxied":false}""")))
        compose.onNodeWithTag("dns-ttl-custom").assertIsSelected()
        compose.onNodeWithTag("dns-ttl").assertTextContains("7200")
        click("dns-proxied")
        compose.onNodeWithTag("dns-ttl-custom").assertDoesNotExist()
        click("dns-proxied")
        compose.onNodeWithTag("dns-ttl").assertTextContains("7200")
        click("dns-ttl-300"); preview()
        compose.runOnIdle { assertEquals(300, previews.single().fields["ttl"]!!.jsonPrimitive.int) }
        click("dns-preview-back"); click("dns-ttl-custom")
        compose.onNodeWithTag("dns-ttl").assertTextContains("7200")
        edit("dns-ttl", "7201")
        for (ttl in listOf("1", "60", "3600", "300")) {
            click("dns-ttl-$ttl")
            compose.onNodeWithTag("dns-ttl-$ttl").assertIsSelected()
            compose.onNodeWithTag("dns-ttl").assertDoesNotExist()
        }
        click("dns-ttl-custom")
        compose.onNodeWithTag("dns-ttl").assertTextContains("7201")
        click("dns-proxied"); preview()
        compose.runOnIdle { assertEquals(1, previews.last().fields["ttl"]!!.jsonPrimitive.int) }
        click("dns-preview-back"); click("dns-proxied")
        compose.onNodeWithTag("dns-ttl").assertTextContains("7201")
        preview()
        compose.runOnIdle { assertEquals(7201, previews.last().fields["ttl"]!!.jsonPrimitive.int) }
    }

    @Test fun unknownNestedFieldsAreRetainedAndBlockUnsafePreview() {
        form(DnsFormDraft("SRV", "@", obj("""{"data":{"priority":10,"weight":5,"port":443,"target":"sip.example.com","future":7}}""")))
        edit("dns-data-port", "8443"); preview()
        compose.onNodeWithTag("dns-form-error").assertIsDisplayed()
        compose.runOnIdle { assertTrue(previews.isEmpty()); assertTrue("future" in latest.fields["data"]!!.jsonObject) }
    }

    @Test fun complexTypesRenderAndPreviewEveryStructuredComponent() {
        form()
        val fixtures = linkedMapOf(
            "CERT" to """{"data":{"algorithm":8,"certificate":"AQID","key_tag":1,"type":9}}""",
            "DNSKEY" to """{"data":{"algorithm":5,"flags":1,"protocol":3,"public_key":"AQID"}}""",
            "DS" to """{"data":{"algorithm":3,"digest":"1234ABCD","digest_type":1,"key_tag":1}}""",
            "LOC" to """{"data":{"altitude":0,"lat_degrees":37,"lat_direction":"N","lat_minutes":46,"lat_seconds":46,"long_degrees":122,"long_direction":"W","long_minutes":23,"long_seconds":35,"precision_horz":0,"precision_vert":0,"size":100}}""",
            "NAPTR" to """{"data":{"flags":"S","order":100,"preference":10,"regex":"","replacement":"_sip._udp.example.com","service":"SIP+D2U"}}""",
            "NS" to """{"content":"ns1.example.com"}""",
            "OPENPGPKEY" to """{"content":"AQID"}""",
            "PTR" to """{"content":"example.com"}""",
            "SMIMEA" to """{"data":{"certificate":"ABCD","matching_type":0,"selector":0,"usage":3}}""",
            "SSHFP" to """{"data":{"algorithm":2,"fingerprint":"ABCD","type":1}}""",
            "SVCB" to """{"data":{"priority":1,"target":".","value":"alpn=\"h3,h2\""}}""",
            "TLSA" to """{"data":{"certificate":"ABCD","matching_type":1,"selector":0,"usage":0}}""",
            "URI" to """{"data":{"target":"https://example.com/service","weight":20},"priority":10}""",
        )
        fixtures.forEach { (type, text) ->
            click("dns-type-$type")
            val expected = obj(text)
            expected.forEach { (key, value) ->
                if (value is JsonObject) value.forEach { (nested, entry) ->
                    edit("dns-$key-$nested", entry.jsonPrimitive.content)
                } else edit("dns-$key", value.jsonPrimitive.content)
            }
            preview()
            compose.onNodeWithTag("dns-form-error").assertDoesNotExist()
            compose.runOnIdle { assertEquals(type, previews.last().type); assertEquals(expected, previews.last().fields) }
            click("dns-preview-back")
        }
    }

    @Test fun structuredJsonArrayRejectsObjectAndPreservesTypedTagsAndSettings() {
        form(DnsFormDraft("A", "@", obj("""{"content":"198.51.100.4"}""")))
        compose.onNodeWithTag("dns-tags").assertDoesNotExist()
        click("dns-advanced")
        edit("dns-tags", """{"url":"https://example.invalid"}""")
        click("dns-advanced"); preview()
        compose.onNodeWithTag("dns-form-error").assertTextContains("标签", substring = true)
        compose.onNodeWithTag("dns-tags").assertExists()
        compose.runOnIdle { assertTrue(previews.isEmpty()) }
        edit("dns-tags", """["team:dns","env:test"]""")
        click("dns-settings-ipv4_only")
        preview()
        compose.runOnIdle {
            assertEquals(obj("""{"content":"198.51.100.4","tags":["team:dns","env:test"],"settings":{"ipv4_only":true}}"""), previews.single().fields)
        }
    }

    @Test fun fullNaptrFormIncludesVisibleEmptyRegexWithoutInventingNumericValues() {
        form(DnsFormDraft("NAPTR", "@", obj("""{"data":{"flags":"S","order":100,"preference":10,"replacement":"_sip._udp.example.com","service":"SIP+D2U"}}""")))
        compose.onNodeWithTag("dns-data-regex").performScrollTo().assertTextContains("")
        preview()
        compose.onNodeWithTag("dns-form-error").assertDoesNotExist()
        compose.runOnIdle { assertEquals("", previews.single().fields["data"]!!.jsonObject["regex"]!!.jsonPrimitive.content) }
    }

    @Test fun fullTxtFormCanPreviewAnIntentionallyEmptyVisibleContent() {
        form(DnsFormDraft("TXT"))
        preview()
        compose.onNodeWithTag("dns-form-error").assertDoesNotExist()
        compose.runOnIdle { assertEquals("", previews.single().fields["content"]!!.jsonPrimitive.content) }
    }

    @Test fun numericInputRejectsJsonStringsNonFiniteFractionalAndLeadingZeroText() {
        form(DnsFormDraft("SRV", "@", obj("""{"data":{"priority":10,"weight":5,"port":443,"target":"sip.example.com"}}""")))
        listOf("NaN", "\"0\"", "1e9999", "1.5", "01").forEach { value ->
            edit("dns-data-port", value); preview()
            compose.runOnIdle { assertTrue("Unexpected preview for $value", previews.isEmpty()) }
            compose.onNodeWithTag("dns-data-port").performScrollTo().assertTextContains(value)
        }
    }

    @Test fun previewExplainsChangedLeavesAndConcurrentWritesOnce() {
        compose.setContent { FlareGoTheme {
            DnsChangePreview(Preview(DnsWriteMode.PATCH, "example.com", setOf("content", "settings", "ttl"),
                listOf("预提交回读不构成强原子并发保证；Cloudflare 未提供 CAS，读取与提交之间仍可能发生竞争。", "额外风险提示")),
                target, {}, {}, {}, fields = listOf(DnsPreviewField("content", "192.0.2.10", "192.0.2.44"),
                    DnsPreviewField("settings.ipv4_only", "true", "false"), DnsPreviewField("ttl", "300", "1")))
        } }
        compose.onAllNodesWithText("CAS", substring = true).assertCountEquals(1)
        compose.onNodeWithTag("dns-preview-cas").assertTextContains("提交", substring = true)
        compose.onNodeWithText("额外风险提示").assertExists()
        listOf("content", "settings", "settings.ipv4_only", "ttl").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onAllNodesWithText("记录内容").assertCountEquals(1)
        compose.onAllNodesWithText("仅 IPv4").assertCountEquals(1)
        compose.onNodeWithText("变更后：\n自动").assertExists()
        compose.onNodeWithText("变更前：\n300 秒").assertExists()
        compose.onNodeWithText("变更后：\n关闭").assertExists()
    }

    @Test fun omittedPatchValueIsShownAsUnchangedRatherThanRemoved() {
        compose.setContent { FlareGoTheme {
            DnsChangePreview(Preview(DnsWriteMode.PATCH, "example.com", setOf("comment"), emptyList()), target,
                { confirmed++ }, {}, { cancelled++ }, fields = listOf(DnsPreviewField("ttl", "3600", null)))
        } }
        compose.onNodeWithText("变更后：\n未提供（保持原值）").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, confirmed) }
    }

    private fun standalonePreview(mode: DnsWriteMode, fontScale: Float = 1f) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                FlareGoTheme { Box(Modifier.fillMaxSize()) {
                    DnsChangePreview(Preview(mode, "very-long-record-name.example.com", setOf("data.port", "comment"), listOf("额外风险提示")),
                        target, { confirmed++ }, {}, { cancelled++ },
                        fields = listOf(DnsPreviewField("data.port", "443", "8443"),
                            DnsPreviewField("comment", "before", "long value ".repeat(80))))
                } }
            }
        }
    }

    @Test fun patchPreviewExplainsDeltaTargetNoCasAndCancelDoesNotConfirm() {
        standalonePreview(DnsWriteMode.PATCH)
        compose.onNodeWithTag("dns-preview-mode").assertTextContains("PATCH 差量", substring = true)
        compose.onNodeWithTag("dns-preview-target").performScrollTo().assertTextContains("测试账号", substring = true)
        compose.onNodeWithTag("dns-preview-target").assertTextContains("example.com", substring = true)
        compose.onNodeWithTag("dns-preview-cas").performScrollTo().assertTextContains("CAS", substring = true)
        click("dns-preview-cancel")
        compose.runOnIdle { assertEquals(0, confirmed); assertEquals(1, cancelled) }
    }

    @Test fun replacePreviewRequiresExplicitConfirmationAndShowsReplacementRisk() {
        standalonePreview(DnsWriteMode.REPLACE)
        compose.onNodeWithTag("dns-preview-mode").assertTextContains("PUT 完整替换")
        compose.onNodeWithTag("dns-preview-semantics").performScrollTo().assertTextContains("默认值", substring = true)
        compose.onNodeWithText("8443", substring = true).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, confirmed) }
        click("dns-preview-confirm")
        compose.runOnIdle { assertEquals(1, confirmed) }
    }

    @Test fun narrowShortScreenLargeFontAndLongTxtKeepBottomActionsReachable() {
        // The test manifest's bare ComponentActivity otherwise pans the whole window behind the IME.
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge()
            compose.activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        form(DnsFormDraft("TXT"), fontScale = 2f)
        val title = compose.onNodeWithText("添加记录").getUnclippedBoundsInRoot()
        compose.runOnIdle { assertTrue("Title overlaps the 24dp system status bar", title.top >= 24.dp) }
        val bounds = compose.onRoot().getUnclippedBoundsInRoot()
        compose.runOnIdle {
            assertEquals("This fixture must run at 320dp width", 320f, bounds.right.value - bounds.left.value, 1f)
            assertTrue("Do not increase viewport height for this test", bounds.bottom.value - bounds.top.value <= 640f)
        }
        val long = "  \"long TXT value\"\n".repeat(40)
        edit("dns-content", long)
        compose.onNodeWithTag("dns-content").performScrollTo().assertIsDisplayed()
        screenshot("narrow-large-font-txt")
        compose.onNodeWithTag("dns-form-cancel").assertIsDisplayed()
        compose.onNodeWithTag("dns-preview").assertIsDisplayed()
        screenshot("narrow-large-font-form-actions")
        preview()
        compose.runOnIdle { assertEquals(long, previews.single().fields["content"]!!.jsonPrimitive.content) }
        compose.onNodeWithTag("dns-preview-confirm").performScrollTo().assertIsDisplayed()
        screenshot("narrow-large-font-preview-confirm")
        click("dns-preview-back")
        compose.onNodeWithTag("dns-content").performScrollTo().assertTextContains(long)
    }

    @Test fun narrowLargeFontReplacementPreviewCanScrollThroughLongValuesToCancel() {
        standalonePreview(DnsWriteMode.REPLACE, fontScale = 2f)
        val title = compose.onNodeWithText("确认 DNS 变更").getUnclippedBoundsInRoot()
        compose.runOnIdle { assertTrue("Preview title overlaps the system status bar", title.top >= 24.dp) }
        compose.onNodeWithTag("dns-preview-cas").performScrollTo().assertIsDisplayed()
        screenshot("narrow-large-font-preview-cas")
        compose.onNodeWithTag("dns-preview-confirm").performScrollTo().assertIsDisplayed()
        click("dns-preview-cancel")
        compose.runOnIdle { assertEquals(0, confirmed); assertEquals(1, cancelled) }
    }

    @Test fun compactListHidesSecondaryControlsAndKeepsMetadataInDetail() {
        val port = pagePort()
        port.mutable.value = port.state.value.copy(detail = null)
        installPage(port)
        compose.onNodeWithTag("dns-record-page-record").assertExists()
        compose.onNodeWithTag("dns-create").assertDoesNotExist()
        compose.onNodeWithTag("dns-filter-name").assertDoesNotExist()
        compose.onNodeWithTag("dns-detail-ttl").assertDoesNotExist()
        compose.onNodeWithTag("dns-add-record").assertExists()
        compose.onNodeWithTag("dns-view-all").assertExists()
        screenshot("dns-compact-list")
        click("dns-record-page-record")
        screenshot("dns-compact-detail")
        compose.onNodeWithTag("dns-detail-ttl").assertTextContains("3600", substring = true)
        click("dns-detail-close")
        compose.onNodeWithTag("dns-record-detail").assertDoesNotExist()
        compose.onNodeWithTag("dns-more").performClick()
        compose.onNodeWithTag("dns-create").assertExists()
        compose.onNodeWithTag("dns-refresh").assertExists()
        screenshot("dns-compact-more")
        compose.runOnIdle { assertTrue(port.intents.none { it is DnsIntent.BeginEdit || it is DnsIntent.Preview || it is DnsIntent.Confirm }) }
    }

    @Test fun mxEditorHasPriorityButNoProxyAndPatchCannotChangeType() {
        form(DnsFormDraft("MX", "@", obj("""{"content":"mail.example.com","priority":10}""")),
            method = DnsWriteMethod.PATCH)
        compose.onNodeWithTag("dns-proxied").assertDoesNotExist()
        compose.onNodeWithTag("dns-type-A").assertDoesNotExist()
        compose.onNodeWithTag("dns-priority").performScrollTo().assertTextContains("10")
        compose.onNodeWithTag("dns-preview").assertTextEquals("核对变更")
        screenshot("dns-edit-mx")
    }

    @Test fun permissionDeniedNeverOffersCachedWriteActions() {
        val port = pagePort()
        port.mutable.value = port.state.value.copy(detail = null, readPermissionDenied = true)
        installPage(port)
        compose.onNodeWithTag("dns-add-record").assertDoesNotExist()
        compose.onNodeWithTag("dns-record-page-record").assertDoesNotExist()
    }

    @Test fun readOnlyDnsListsDataButDoesNotOfferMutations() {
        val port = pagePort()
        port.mutable.value = port.state.value.copy(detail = null, writePermissionDenied = true)
        installPage(port)
        compose.onNodeWithTag("dns-add-record").assertDoesNotExist()
        click("dns-record-page-record")
        compose.onNodeWithTag("dns-detail-ttl").assertExists()
        compose.onNodeWithTag("dns-detail-patch").assertDoesNotExist()
        compose.onNodeWithTag("dns-detail-replace").assertDoesNotExist()
        compose.onNodeWithTag("dns-detail-delete").assertDoesNotExist()
    }

    @Test fun cachedRowCanBeInspectedWithoutGrantingWriteAuthority() {
        val port = pagePort()
        port.mutable.value = port.state.value.copy(detail = null, fromCache = true, error = "离线")
        installPage(port)
        click("dns-record-page-record")
        compose.onNodeWithTag("dns-detail-ttl").assertExists()
        compose.onNodeWithTag("dns-detail-patch").assertDoesNotExist()
        compose.onNodeWithTag("dns-detail-delete").assertDoesNotExist()
        compose.runOnIdle { assertTrue(port.intents.none { it is DnsIntent.Preview || it is DnsIntent.Confirm }) }
    }

    private fun pagePort(type: String = "SRV"): TestDnsPagePort {
        val fields = if (type == "SRV") obj("""{"data":{"priority":10,"weight":5,"port":443,"target":"sip.example.com"},"ttl":3600,"comment":"keep"}""")
            else obj("""{"content":"opaque"}""")
        val row = DnsRecordView("page-record", type, "_sip._tcp.example.com", null, 3600, false, null, fields,
            if (type == "FUTURE") "未来类型仅支持查看" else null, if (type == "FUTURE") setOf("future") else emptySet())
        return TestDnsPagePort(DnsPageState(scope = pageScope, zoneName = "example.com", rows = listOf(row), detail = row,
            records = listOf(DnsRecordDocument(row.id, pageScope, JsonObject(fields + obj("""{"id":"page-record","type":"$type","name":"${row.name}"}"""))))))
    }

    private fun installPage(port: TestDnsPagePort) {
        compose.setContent { FlareGoTheme { val state by port.state.collectAsState(); DnsPage(state, port::onIntent) } }
    }

    @Test fun enablingProxyInPatchAlsoPreviewsAutomaticTtl() {
        val port = pagePort("A")
        val row = port.state.value.rows.single().copy(content = "192.0.2.10",
            fields = obj("""{"content":"192.0.2.10","ttl":3600,"proxied":false}"""))
        port.mutable.value = port.state.value.copy(rows = listOf(row), detail = row)
        installPage(port)
        click("dns-detail-patch"); click("dns-proxied"); preview()
        compose.runOnIdle {
            val delta = port.intents.filterIsInstance<DnsIntent.Preview>().single().input!!.fields
            assertEquals(obj("""{"proxied":true,"ttl":1}"""), delta)
        }
    }

    @Test fun pagePatchUsesOnlyEditedNestedFieldAndInvalidatesUnparsedText() {
        val port = pagePort(); installPage(port)
        click("dns-detail-patch"); edit("dns-data-port", "oops")
        compose.runOnIdle { assertTrue(port.intents.last() == DnsIntent.DraftInvalidated) }
        preview()
        compose.runOnIdle { assertTrue(port.intents.none { it is DnsIntent.Preview }) }
        edit("dns-data-port", "8443"); preview()
        compose.runOnIdle {
            val intent = port.intents.filterIsInstance<DnsIntent.Preview>().single()
            assertEquals(DnsWriteMode.PATCH, intent.mode)
            assertEquals(obj("""{"data":{"port":8443}}"""), intent.input!!.fields)
            assertEquals("_sip._tcp.example.com", intent.input!!.name)
            assertEquals("SRV", intent.input!!.type)
            assertTrue(port.intents.none { it is DnsIntent.Confirm })
        }
        click("dns-preview-back")
        compose.onNodeWithTag("dns-data-port").performScrollTo().assertTextContains("8443")
        click("dns-form-cancel")
        compose.runOnIdle { assertTrue(port.intents.last() == DnsIntent.Cancel); assertTrue(port.intents.none { it is DnsIntent.Confirm }) }
    }

    @Test fun patchCanSwitchToReplacementForSameRecordWithoutSending() {
        val port = pagePort(); installPage(port)
        click("dns-detail-patch"); edit("dns-data-port", "8443")
        compose.onNodeWithTag("dns-switch-replace").assertTextContains("覆盖", substring = true)
        click("dns-switch-replace")
        compose.onNodeWithTag("dns-type-MX").assertExists()
        compose.onNodeWithTag("dns-data-port").assertTextContains("8443")
        click("dns-type-MX")
        edit("dns-content", "mail.example.com"); edit("dns-priority", "10"); preview()
        compose.onNodeWithTag("dns-preview-mode").assertTextContains("PUT 完整替换")
        compose.runOnIdle {
            val intent = port.intents.filterIsInstance<DnsIntent.Preview>().single()
            assertEquals(DnsWriteMode.REPLACE, intent.mode)
            assertEquals("page-record", intent.recordId)
            assertEquals("MX", intent.input!!.type)
            assertTrue(port.intents.none { it is DnsIntent.Confirm })
        }
        click("dns-preview-back")
        compose.onNodeWithTag("dns-type-MX").assertIsSelected()
        compose.onNodeWithTag("dns-priority").assertTextContains("10")
    }

    @Test fun unknownFieldsDisableReplacementButAllowSafePatch() {
        val port = pagePort()
        val row = port.state.value.rows.single().copy(unknownFields = setOf("settings.future"))
        port.mutable.value = port.state.value.copy(rows = listOf(row), detail = row)
        installPage(port)
        compose.onNodeWithTag("dns-detail-replace").assertDoesNotExist()
        compose.onNodeWithText("无法完整替换", substring = true).assertExists()
        click("dns-detail-patch")
        compose.onNodeWithTag("dns-switch-replace").assertDoesNotExist()
        compose.onNodeWithText("无法完整替换", substring = true).assertExists()
    }

    @Test fun submittingDoesNotExposeDraftOrRespondToSystemBack() {
        val port = pagePort()
        installPage(port)
        click("dns-detail-patch"); edit("dns-data-port", "8443")
        hideKeyboard()
        compose.runOnIdle { port.mutable.value = port.state.value.copy(submitting = true) }
        compose.onNodeWithTag("dns-submitting").assertIsDisplayed()
        compose.onNodeWithTag("dns-form-cancel").assertDoesNotExist()
        compose.onNodeWithTag("dns-preview").assertDoesNotExist()
        androidx.test.espresso.Espresso.pressBack()
        compose.runOnIdle {
            assertTrue(port.intents.none { it is DnsIntent.Cancel || it is DnsIntent.BackToDraft })
            port.mutable.value = port.state.value.copy(submitting = false, error = "确认失败")
        }
        compose.onNodeWithTag("dns-form-cancel").assertIsEnabled()
        compose.onNodeWithTag("dns-data-port").assertTextContains("8443")
    }

    @Test fun pagePutHasSeparatePreviewAndConfirmsOnlyDisplayedIdAndRevision() {
        val port = pagePort(); installPage(port)
        click("dns-detail-replace"); edit("dns-data-port", "8443"); preview()
        compose.onNodeWithTag("dns-preview-mode").assertTextContains("PUT 完整替换")
        compose.onNodeWithTag("dns-preview-semantics").performScrollTo().assertTextContains("默认值", substring = true)
        compose.runOnIdle {
            assertEquals(DnsWriteMode.REPLACE, port.intents.filterIsInstance<DnsIntent.Preview>().single().mode)
            assertEquals(3600, port.intents.filterIsInstance<DnsIntent.Preview>().single().input!!.fields["ttl"]!!.jsonPrimitive.int)
            assertTrue(port.intents.none { it is DnsIntent.Confirm })
        }
        val prepared = port.state.value.preparedChange!!
        click("dns-preview-confirm")
        compose.runOnIdle { assertEquals(DnsIntent.Confirm(prepared.id, prepared.revision), port.intents.last()) }
    }

    @Test fun pageFilterPagingAndReadonlyFutureDetailUsePublicIntents() {
        val port = pagePort("FUTURE")
        port.mutable.value = port.state.value.copy(detail = null, next = PageToken.Number(2))
        installPage(port)
        compose.onNodeWithText("DNS 解析 · 已加载 1 条").assertExists()
        click("dns-view-all")
        compose.onNodeWithTag("dns-more").performClick(); click("dns-filter-open"); edit("dns-filter-name", "www"); edit("dns-filter-type", "TXT"); compose.onNodeWithTag("dns-filter-apply").performClick()
        compose.runOnIdle { assertEquals(DnsIntent.Load(pageScope, DnsFilter(name = "www", type = "TXT")), port.intents.last()) }
        click("dns-load-more")
        compose.runOnIdle { assertEquals(DnsIntent.LoadMore, port.intents.last()) }
        click("dns-record-page-record")
        compose.onNodeWithTag("dns-detail-readonly").performScrollTo().assertTextContains("仅支持查看", substring = true)
        compose.onNodeWithTag("dns-detail-patch").assertDoesNotExist()
        compose.onNodeWithTag("dns-detail-replace").assertDoesNotExist()
        click("dns-raw-toggle")
        compose.onNodeWithTag("dns-raw-readonly").performScrollTo().assertTextContains("opaque", substring = true)
        compose.runOnIdle { assertTrue(port.intents.none { it is DnsIntent.Preview || it is DnsIntent.Confirm }) }
    }

    @Test fun pageUnknownTaskOffersReadOnlyReconcileAndBlocksWrites() {
        val port = pagePort()
        val task = OperationTask("task-page", pageScope.connectionId, pageScope, "dns-records-for-a-zone-patch-dns-record",
            ResourceRef(pageScope, "dns_record", "page-record"), "a".repeat(64), "b".repeat(64), TaskState.UNKNOWN,
            "结果未知，请只读核对", null, null, 1, 1)
        port.mutable.value = port.state.value.copy(pendingTask = task)
        installPage(port)
        compose.onNodeWithTag("dns-detail-patch").assertDoesNotExist()
        click("dns-task-reconcile")
        compose.runOnIdle { assertEquals(DnsIntent.Reconcile(task.id), port.intents.last()); assertTrue(port.intents.none { it is DnsIntent.Preview || it is DnsIntent.Confirm }) }
    }

    @Test fun pageAccountReplacementDropsLocalTextAndStalePreview() {
        val port = pagePort(); installPage(port)
        click("dns-detail-patch"); edit("dns-data-port", "8443"); preview()
        val old = port.state.value.preparedChange!!
        compose.runOnIdle { port.mutable.value = DnsPageState(scope = ZoneScope(AccountScope("new-connection", "new-account"), "new-zone"),
            revision = old.revision + 1, editorRevision = 10) }
        compose.onNodeWithTag("dns-preview-confirm").assertDoesNotExist()
        compose.onNodeWithTag("dns-data-port").assertDoesNotExist()
        compose.runOnIdle { assertTrue(port.intents.none { it is DnsIntent.Confirm }) }
    }

    @Test fun pageMissingFreshProviderZoneNameCannotOpenDnsForm() {
        val port = pagePort()
        port.mutable.value = port.state.value.copy(zoneName = null, mode = DnsWriteMode.PATCH,
            draft = DnsRecordInput("SRV", "_sip._tcp.example.com", port.state.value.detail!!.fields))
        installPage(port)
        compose.onNodeWithTag("dns-zone-name-required").assertExists()
        compose.onNodeWithTag("dns-data-port").assertDoesNotExist()
        compose.runOnIdle { assertTrue(port.intents.none { it is DnsIntent.Preview || it is DnsIntent.Confirm }) }
    }

    @Test fun pageCreateAndDeleteBothWaitForExplicitPreviewAndConfirm() {
        val port = pagePort(); installPage(port)
        click("dns-detail-close"); compose.onNodeWithTag("dns-more").performClick(); click("dns-create"); click("dns-type-TXT"); edit("dns-content", "  \"new\"\nline  "); preview()
        compose.runOnIdle {
            val intent = port.intents.filterIsInstance<DnsIntent.Preview>().single()
            assertEquals(DnsWriteMode.CREATE, intent.mode)
            assertEquals("  \"new\"\nline  ", intent.input!!.fields["content"]!!.jsonPrimitive.content)
            assertTrue(port.intents.none { it is DnsIntent.Confirm })
        }
        click("dns-preview-cancel")
        click("dns-record-page-record")
        click("dns-detail-delete")
        compose.runOnIdle { assertEquals(1, port.intents.filterIsInstance<DnsIntent.Preview>().size) }
        click("dns-delete-preview")
        compose.runOnIdle {
            val intent = port.intents.filterIsInstance<DnsIntent.Preview>().last()
            assertEquals(DnsIntent.Preview(null, DnsWriteMode.DELETE, "page-record"), intent)
            assertTrue(port.intents.none { it is DnsIntent.Confirm })
        }
        click("dns-preview-confirm")
        compose.runOnIdle { assertEquals(1, port.intents.filterIsInstance<DnsIntent.Confirm>().size) }
    }

    @Test fun appOptionalManagementRoutesZonesAndKeepsFiveBottomTabs() {
        val dns = pagePort()
        val connection = demoConnections.first()
        val account = AccountScope(connection.id, connection.accountId)
        val zone = ZoneDetails(ZoneScope(account, "ui-zone"), "ui.example.com", "pending", false, "full",
            listOf("ada.ns.cloudflare.com", "ben.ns.cloudflare.com"), JsonObject(emptyMap()))
        val zones = object : ZonePagePort {
            val mutable = MutableStateFlow(ZonePageState(account = account, zones = listOf(zone), demo = true))
            override val state: StateFlow<ZonePageState> = mutable
            override fun onIntent(intent: ZoneIntent) {
                when (intent) {
                    is ZoneIntent.Open -> mutable.value = mutable.value.copy(selected = zone)
                    is ZoneIntent.Load -> mutable.value = if (intent.account == account) ZonePageState(account = account, zones = listOf(zone), demo = true)
                        else ZonePageState(account = intent.account)
                    ZoneIntent.Clear -> mutable.value = ZonePageState()
                    else -> Unit
                }
            }
        }
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember { AppController(scope, SessionFactory { DemoSession(it) }, MemoryStore(), demoConnections) }
            FlareGoApp(controller, {}, {}, management = CloudflareManagement(dns, zones))
        }
        compose.onNodeWithTag("nav-domains").performClick()
        click("zone-row-ui-zone")
        compose.onNodeWithTag("zone-tab-dns").assertIsSelected()
        compose.runOnIdle { assertTrue(dns.intents.contains(DnsIntent.Ensure(zone.ref))) }
        compose.onNodeWithTag("zone-tab-details").performClick()
        compose.onNodeWithTag("zone-nameservers").performScrollTo().assertTextContains("ada.ns.cloudflare.com", substring = true)
        listOf("overview", "domains", "resources", "billing", "accounts").forEach { compose.onNodeWithTag("nav-$it").assertExists() }
        compose.onNodeWithTag("zone-demo-notice").assertExists()
        compose.onNodeWithContentDescription("切换云账号").performClick()
        compose.onNodeWithText(demoConnections[1].name).performClick()
        compose.onNodeWithText("ui.example.com", substring = true).assertDoesNotExist()
        compose.runOnIdle { zones.mutable.value = ZonePageState(account = account, selected = zone, error = "old-account-error") }
        compose.onNodeWithText("old-account-error").assertDoesNotExist()
    }
    // Round-4 acceptance: the fixed 36dp type badge truncated CNAME to "C..." at fontScale 2.
    // The badge must grow to keep the whole type readable and keep the row actions reachable.
    private fun installPageLargeFont(port: TestDnsPagePort, widthDp: Int) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                FlareGoTheme {
                    Surface(Modifier.width(widthDp.dp).fillMaxHeight()) {
                        val state by port.state.collectAsState()
                        DnsPage(state, port::onIntent)
                    }
                }
            }
        }
    }

    private fun assertTypeBadgeFullyReadable(type: String) {
        val badge = compose.onNodeWithText(type, useUnmergedTree = true)
        badge.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        badge.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        // softWrap=false 下 didOverflowWidth/hasVisualOverflow 会按约束宽度永久为 true，
        // 因此用“节点宽度 >= 实际行宽”判断是否被自身边界裁掉。
        val lineWidth = layout.multiParagraph.getLineWidth(0)
        assertTrue("类型徽标宽度应至少包含完整行文本", layout.size.width >= lineWidth)
        assertTrue("类型徽标不应退化为 36dp 固定宽度", layout.size.width > 100f)
    }

    @Test fun dnsTypeBadgeKeepsFullTypeNameOnNarrowLargeFont() {
        val port = pagePort(type = "CNAME")
        port.mutable.value = port.state.value.copy(detail = null)
        installPageLargeFont(port, 320)
        assertTypeBadgeFullyReadable("CNAME")
        compose.onNodeWithTag("dns-record-page-record").assertIsDisplayed()
        compose.onNodeWithTag("dns-record-menu-page-record").assertIsDisplayed()
    }

    @Test fun dnsTypeBadgeKeepsFullTypeNameAtPhoneWidthLargeFont() {
        val port = pagePort(type = "CNAME")
        port.mutable.value = port.state.value.copy(detail = null)
        installPageLargeFont(port, 411)
        assertTypeBadgeFullyReadable("CNAME")
        compose.onNodeWithTag("dns-record-page-record").assertIsDisplayed()
        compose.onNodeWithTag("dns-record-menu-page-record").assertIsDisplayed()
    }

}

/** Fake the documented port only; never pretend these intents reached a cloud API. */

private class TestDnsPagePort(initial: DnsPageState) : DnsPagePort {
    val mutable = MutableStateFlow(initial)
    override val state: StateFlow<DnsPageState> = mutable
    val intents = mutableListOf<DnsIntent>()
    override fun onIntent(intent: DnsIntent) {
        intents += intent
        val s = mutable.value
        when (intent) {
            is DnsIntent.Open -> mutable.value = s.copy(detail = s.rows.single { it.id == intent.recordId }, selected = s.records.firstOrNull { it.id == intent.recordId })
            is DnsIntent.BeginEdit -> {
                val row = s.rows.single { it.id == intent.recordId }
                mutable.value = s.copy(mode = intent.mode, editingRecordId = row.id, detail = row,
                    draft = DnsRecordInput(row.type, row.name, row.fields), editorRevision = s.editorRevision + 1)
            }
            is DnsIntent.BeginCreate -> mutable.value = s.copy(mode = DnsWriteMode.CREATE, draft = DnsRecordInput(intent.type, "@", JsonObject(emptyMap())), editorRevision = s.editorRevision + 1)
            is DnsIntent.BeginDelete -> mutable.value = s.copy(mode = DnsWriteMode.DELETE, editingRecordId = intent.recordId, draft = null, preparedChange = null, editorRevision = s.editorRevision + 1)
            DnsIntent.DraftInvalidated -> mutable.value = s.copy(revision = s.revision + 1, preparedChange = null)
            is DnsIntent.Preview -> mutable.value = s.copy(draft = intent.input, mode = intent.mode,
                preparedChange = DnsPreparedPreview("ui-plan", s.revision, Preview(intent.mode, intent.input?.name ?: s.detail!!.name,
                    intent.input?.fields?.keys ?: setOf("deleted"), emptyList()), s.scope!!, intent.recordId,
                    s.detail?.let { DnsRecordInput(it.type, it.name, it.fields) }, intent.input))
            DnsIntent.BackToDraft -> mutable.value = s.copy(preparedChange = null)
            DnsIntent.Cancel -> mutable.value = s.copy(mode = null, draft = null, preparedChange = null, editorRevision = s.editorRevision + 1)
            DnsIntent.CloseDetail -> mutable.value = s.copy(detail = null, selected = null)
            DnsIntent.Clear -> mutable.value = DnsPageState()
            else -> Unit
        }
    }
}
