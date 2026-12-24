package dev.sawtstudio.flow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityFieldClassifierTest {

    @Test
    fun restrictedBankingPackagesDetectedForSaudiGulfAndGlobalApps() {
        val restricted = listOf(
            "com.alrajhibank.retail",
            "com.alahli.mobile",
            "com.alinma.retail",
            "com.riyadbank.mobile",
            "com.bankalbilad",
            "com.stcpay",
            "com.urpay.app",
            "sa.mada.madapay",
            "sa.gov.nic.myid",
            "sa.gov.moi.absher",
            "com.snb.mobile",
            "sa.com.anb.mobile",
            "com.paypal.android.p2pmobile",
            "com.google.android.apps.walletnfcrel",
            "com.samsung.android.spay",
            "com.x8bit.bitwarden",
            "com.revolut.revolut"
        )
        for (pkg in restricted) {
            assertTrue("Expected banking/sensitive package: $pkg", AccessibilityFieldClassifier.isRestrictedBankingPackage(pkg))
        }
    }

    @Test
    fun mainstreamChatSocialBrowserAppsNeverFlaggedAsBanking() {
        val allowed = listOf(
            null,
            "",
            "com.whatsapp",
            "com.zhiliaoapp.musically",
            "com.android.chrome",
            "com.sec.android.app.sbrowser",
            "org.telegram.messenger",
            "com.twitter.android",
            "com.instagram.android",
            "com.snapchat.android",
            "com.google.android.gm",
            "com.samsung.android.app.notes",
            "com.clockwise.app"
        )
        for (pkg in allowed) {
            assertFalse("Unexpected false positive for package: $pkg", AccessibilityFieldClassifier.isRestrictedBankingPackage(pkg))
        }
    }

    @Test
    fun sensitiveFieldsDetectedAcrossPasswordInputTypesViewIdsAndArabicHints() {
        val c = AccessibilityFieldClassifier

        assertTrue(c.isSensitiveField(isPassword = true, inputType = c.TYPE_CLASS_TEXT))
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT or c.TYPE_TEXT_VARIATION_PASSWORD))
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT or c.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT or c.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_NUMBER))
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_PHONE))

        // camelCase & snake_case view IDs
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/etOtpCode"))
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/et_pin_input"))
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/cvvField"))
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/userPassword"))

        // Arabic hints
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, hintText = "أدخل رمز التحقق"))
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, hintText = "كلمة المرور"))

        // Custom PinView / OtpView classes
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, className = "com.chaos.view.PinView"))
    }

    @Test
    fun normalTextFieldsNeverFalsePositiveAsSensitive() {
        val c = AccessibilityFieldClassifier
        assertFalse(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.whatsapp:id/entry", hintText = "Message"))
        assertFalse(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/opinionText", hintText = "Share your opinion"))
        assertFalse(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/hotspotName", hintText = "Hotspot"))
        assertFalse(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/shippingAddress", hintText = "Shipping address"))
        assertFalse(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, hintText = "اكتب رسالتك هنا"))
    }

    @Test
    fun searchFieldsDetectedWhileBrowserUrlBarsAreStrictlyExcluded() {
        val c = AccessibilityFieldClassifier

        // Positive in-app search fields
        assertTrue(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT,
                viewIdResourceName = "com.whatsapp:id/search_src_text",
                packageName = "com.whatsapp"
            )
        )
        assertTrue(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT,
                viewIdResourceName = "com.zhiliaoapp.musically:id/et_search_kw",
                packageName = "com.zhiliaoapp.musically"
            )
        )
        assertTrue(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT or c.TYPE_TEXT_VARIATION_FILTER,
                packageName = "com.samsung.android.app.notes"
            )
        )
        assertTrue(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT,
                className = "androidx.appcompat.widget.SearchView\$SearchAutoComplete",
                packageName = "com.example.app"
            )
        )
        assertTrue(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT,
                hintText = "ابحث في الرسائل",
                packageName = "org.telegram.messenger"
            )
        )
        assertTrue(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT,
                imeActionLabel = "Search",
                packageName = "com.twitter.android"
            )
        )

        // Browser URL bars MUST be excluded (return false!)
        assertFalse(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT or c.TYPE_TEXT_VARIATION_URI,
                viewIdResourceName = "com.android.chrome:id/url_bar",
                hintText = "Search or type URL",
                packageName = "com.android.chrome"
            )
        )
        assertFalse(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT,
                viewIdResourceName = "com.sec.android.app.sbrowser:id/location_bar_edit_text",
                hintText = "Search or enter web address",
                packageName = "com.sec.android.app.sbrowser"
            )
        )
        assertFalse(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT,
                viewIdResourceName = "org.mozilla.firefox:id/mozac_browser_toolbar_edit_url_view",
                hintText = "Search or enter address",
                packageName = "org.mozilla.firefox"
            )
        )
        assertFalse(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT,
                viewIdResourceName = "com.brave.browser:id/omnibox",
                hintText = "Search or type web address",
                packageName = "com.brave.browser"
            )
        )
        assertFalse(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT or c.TYPE_TEXT_VARIATION_URI,
                hintText = "ابحث أو اكتب عنوان ويب",
                packageName = "com.microsoft.emmx"
            )
        )

        // Regular chat input is NOT a search field
        assertFalse(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT,
                viewIdResourceName = "com.whatsapp:id/entry",
                hintText = "رسالة",
                packageName = "com.whatsapp"
            )
        )
    }

    @Test
    fun camelCaseSearchViewIdsDetectedAndDuckDuckGoOmnibarExcluded() {
        val c = AccessibilityFieldClassifier
        assertTrue(c.isSearchField(c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/etSearchBox"))
        assertTrue(c.isSearchField(c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/searchInput"))
        assertTrue(c.isSearchField(c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/etQuery"))

        // DuckDuckGo omnibar must be excluded as a browser URL bar even without URL hint text
        assertFalse(
            c.isSearchField(
                inputType = c.TYPE_CLASS_TEXT,
                viewIdResourceName = "com.duckduckgo.mobile.android:id/omnibarTextInput",
                packageName = "com.duckduckgo.mobile.android"
            )
        )
    }

    @Test
    fun sensitiveFieldsDetectDigitSuffixedAcronymIdsAndNormalizedArabicHints() {
        val c = AccessibilityFieldClassifier
        val sensitiveIds = listOf(
            "com.app:id/cvv2",
            "com.app:id/cvc2",
            "com.app:id/otp1",
            "com.app:id/etOtp1",
            "com.app:id/pin1",
            "com.app:id/CVVInput",
            "com.app:id/OTPField",
            "com.app:id/PINInput",
            "com.app:id/IBANNumber",
            "com.app:id/etOTPField",
            "com.app:id/etOTPCode"
        )
        for (id in sensitiveIds) {
            assertTrue("Expected sensitive viewId: $id", c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = id))
        }

        // Diacritized and ha-ending Arabic password hints
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, hintText = "أدخل كَلِمَة السِّر"))
        assertTrue(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, hintText = "كلمه المرور"))

        // Ensure zero false positives on benign words containing pin/otp/ip
        assertFalse(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/opinion_input"))
        assertFalse(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/spin_box"))
        assertFalse(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/hotspot_name"))
        assertFalse(c.isSensitiveField(false, c.TYPE_CLASS_TEXT, viewIdResourceName = "com.app:id/shipping_address"))
    }

    @Test
    fun nonBankingAppsContainingBankWordNeverFalsePositive() {
        val nonBanking = listOf(
            "com.bankai.anime",
            "com.powerbank.monitor",
            "com.wordbank.study",
            "com.foodbank.charity",
            "com.payment.info"
        )
        for (pkg in nonBanking) {
            assertFalse("Unexpected banking false positive for: $pkg", AccessibilityFieldClassifier.isRestrictedBankingPackage(pkg))
        }
    }
}
