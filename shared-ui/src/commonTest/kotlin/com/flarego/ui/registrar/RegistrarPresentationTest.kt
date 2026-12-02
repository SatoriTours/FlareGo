package com.flarego.ui.registrar

import com.flarego.core.model.CloudFailureCode
import com.flarego.core.model.RegistrarCandidate
import com.flarego.core.model.RegistrarDomain
import com.flarego.core.model.RegistrarIntent
import com.flarego.core.model.RegistrarSearch
import com.flarego.core.model.RegistrarStage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RegistrarPresentationTest {
    @Test
    fun formatPriceHandlesCurrencyAndDeduplicates() {
        assertEquals("USD 10.11", formatRegistrarPrice("USD", "10.11"))
        assertEquals("USD 9.48", formatRegistrarPrice(" usd ".trim().uppercase(), " 9.48 "))
        assertEquals("USD 10.11", formatRegistrarPrice("USD", "USD 10.11"))
        assertEquals("10.11", formatRegistrarPrice(null, "10.11"))
    }

    @Test
    fun formatExpiryDateShortensIsoTimestamps() {
        assertEquals("2027-06-15", formatExpiryDate("2027-06-15T00:00:00Z"))
        assertEquals("2028-06-15", formatExpiryDate("2028-06-15"))
        assertEquals("未提供", formatExpiryDate(null))
        assertEquals("未提供", formatExpiryDate("   "))
    }

    @Test
    fun ownedDomainSubtitleFormatsExpiryAndRenewLabel() {
        val domain = RegistrarDomain("example.com", "2027-06-15T00:00:00Z", false, "active")
        assertEquals("到期日 2027-06-15 · 续费", ownedDomainSubtitle(domain))
        val missing = RegistrarDomain("example.org", null, null, "active")
        assertEquals("到期日 未提供 · 续费", ownedDomainSubtitle(missing))
    }

    @Test
    fun normalizeForComparisonIgnoresCaseAndWhitespace() {
        assertEquals("example.com", normalizeForComparison("  Example.COM "))
        assertEquals("coffeeshop", normalizeForComparison("Coffee  Shop"))
    }

    @Test
    fun findStageAndHintMatchCaseInsensitively() {
        val map = mapOf("example.net" to RegistrarStage.PENDING)
        assertEquals(RegistrarStage.PENDING, map.findStage("example.net"))
        assertEquals(RegistrarStage.PENDING, map.findStage("EXAMPLE.NET"))
        assertNull(map.findStage("example.org"))

        val hints = mapOf("verify.org" to "  请核对注册邮箱中的确认邮件  ")
        assertEquals("请核对注册邮箱中的确认邮件", hints.findHint("VERIFY.ORG"))
        assertNull(hints.findHint("other.org"))
    }

    @Test
    fun matchedRenewalNoticeBindsStrictlyToSameDomain() {
        val state = RegistrarSearch(
            renewalNotice = "已读取新的到期日，请核对官方记录",
            renewalNoticeDomain = "example.com",
        )
        assertEquals("已读取新的到期日，请核对官方记录", matchedRenewalNoticeFor(state, "example.com"))
        assertEquals("已读取新的到期日，请核对官方记录", matchedRenewalNoticeFor(state, "EXAMPLE.COM"))
        assertNull(matchedRenewalNoticeFor(state, "example.org"))
        assertNull(matchedRenewalNoticeFor(state.copy(renewalNoticeDomain = null), "example.com"))
    }

    @Test
    fun resolveRegistrarEntryPrioritizesLocalOrderOverOwnedAndRequiresActiveOwnedForDns() {
        val candidate = RegistrarCandidate("alpha.org", false, "standard", "USD", "9.48", "9.48")

        // Non-SUCCEEDED local order ALWAYS wins over owned (even registration_pending or active).
        for (stage in listOf(RegistrarStage.PENDING, RegistrarStage.ACTION_REQUIRED, RegistrarStage.BLOCKED, RegistrarStage.UNKNOWN, RegistrarStage.FAILED)) {
            val state = RegistrarSearch(
                orders = mapOf("alpha.org" to stage),
                orderActionHints = mapOf("alpha.org" to "请核对注册邮箱中的确认邮件"),
                owned = listOf(RegistrarDomain("alpha.org", null, false, "registration_pending")),
            )
            val fromCandidate = resolveRegistrarEntry("alpha.org", state, candidate)
            val fromOwnedExact = resolveRegistrarEntry("alpha.org", state)
            assertEquals(RegistrarRowAction.OPEN_ORDER, fromCandidate.action)
            assertEquals(RegistrarRowAction.OPEN_ORDER, fromOwnedExact.action)
            assertEquals(RegistrarIntent.Select("alpha.org"), fromCandidate.toIntent())
            assertEquals(fromCandidate.action, fromOwnedExact.action)
        }

        // Non-active owned without local order must NOT be labeled registered, payable, or DNS.
        val pendingOwnedOnly = RegistrarSearch(
            owned = listOf(RegistrarDomain("alpha.org", null, false, "registration_pending")),
        )
        val pendingOwnedSpec = resolveRegistrarEntry("alpha.org", pendingOwnedOnly, candidate)
        assertEquals(RegistrarRowAction.NONE, pendingOwnedSpec.action)
        assertNull(pendingOwnedSpec.toIntent())
        assertFalse(pendingOwnedSpec.subtitle.contains("已注册"))

        // Explicitly active owned without local order promotes DNS.
        val activeOwned = RegistrarSearch(
            owned = listOf(RegistrarDomain("alpha.org", "2027-06-15T00:00:00Z", false, "active")),
        )
        val activeSpec = resolveRegistrarEntry("alpha.org", activeOwned, candidate)
        assertEquals(RegistrarRowAction.OPEN_DNS, activeSpec.action)
        assertEquals(RegistrarIntent.OpenDns("alpha.org"), activeSpec.toIntent())

        // SUCCEEDED local order promotes DNS.
        val succeeded = RegistrarSearch(orders = mapOf("alpha.org" to RegistrarStage.SUCCEEDED))
        assertEquals(RegistrarRowAction.OPEN_DNS, resolveRegistrarEntry("alpha.org", succeeded).action)
    }

    @Test
    fun ownedListPermissionDeniedRequiresTypedFailureCodeNotLocalizedMessage() {
        assertFalse(isOwnedListPermissionDenied(null))
        assertFalse(
            isOwnedListPermissionDenied(
                RegistrarSearch(
                    ownedError = "无访问权限；请检查 Token 的服务权限和账号范围",
                    ownedErrorCode = null,
                ),
            ),
        )
        assertFalse(
            isOwnedListPermissionDenied(
                RegistrarSearch(
                    ownedError = "无访问权限；请检查 Token 的服务权限和账号范围",
                    ownedErrorCode = CloudFailureCode.UNAVAILABLE,
                ),
            ),
        )
        assertFalse(
            isOwnedListPermissionDenied(
                RegistrarSearch(
                    ownedError = "Token 已失效",
                    ownedErrorCode = CloudFailureCode.CREDENTIAL_EXPIRED,
                ),
            ),
        )
        assertTrue(
            isOwnedListPermissionDenied(
                RegistrarSearch(
                    ownedError = "无访问权限；请检查 Token 的服务权限和账号范围",
                    ownedErrorCode = CloudFailureCode.PERMISSION_REQUIRED,
                ),
            ),
        )
    }
}
