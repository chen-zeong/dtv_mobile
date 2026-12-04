package dtv.mobile.platform.douyu

import android.content.Context
import android.webkit.CookieManager
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature

class DouyuCookieStoreAndroid(
  appContext: Context,
) {
  private val prefs = appContext.getSharedPreferences("dtv_douyu", Context.MODE_PRIVATE)

  /** 斗鱼登录 WebView 用独立 Profile，退出登录只清这个 CookieJar。 */
  fun webViewProfileName(): String? {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return null
    return DOUYU_WEBVIEW_PROFILE
  }

  fun webViewCookieManager(): CookieManager {
    val name = webViewProfileName()
      ?: return CookieManager.getInstance()
    return runCatching { ProfileStore.getInstance().getOrCreateProfile(name).cookieManager }
      .getOrNull()
      ?: CookieManager.getInstance()
  }

  fun getCookie(): String? = prefs.getString("cookie", null)?.takeIf { it.isNotBlank() }

  fun isLoggedIn(): Boolean = DouyuCookieHeader.isLoggedIn(getCookie())

  fun mergeFromCookieHeader(cookieHeader: String) {
    if (cookieHeader.isBlank()) return
    val existing = DouyuCookieHeader.parse(getCookie().orEmpty())
    val updated = linkedMapOf<String, String>().apply {
      putAll(existing)
      DouyuCookieHeader.parse(cookieHeader).forEach { (name, value) ->
        if (name.isNotBlank() && value.isNotBlank()) put(name, value)
      }
    }
    val header = updated.entries.joinToString("; ") { (name, value) -> "$name=$value" }
    val sanitized = DouyuCookieHeader.sanitize(header)
    if (sanitized.isNotBlank()) prefs.edit().putString("cookie", sanitized).apply()
  }

  fun clear() {
    prefs.edit().remove("cookie").apply()
    // 支持 MULTI_PROFILE 时只清斗鱼 Profile；不支持时 webViewCookieManager()
    // 返回的应用共享 CookieManager 同样走下面的逐域名逐字段删除，不做全量清空。
    clearWebViewCookies(webViewCookieManager())
  }

  private fun clearWebViewCookies(cookieManager: CookieManager) {
    DOUYU_COOKIE_URLS.forEach { url ->
      val names = runCatching { cookieManager.getCookie(url) }
        .getOrNull()
        .orEmpty()
        .split(';')
        .mapNotNull { segment ->
          segment.substringBefore('=', "").trim().takeIf { it.isNotEmpty() }
        }
        .toSet() + DOUYU_COOKIE_NAMES
      names.forEach { name ->
        runCatching {
          cookieManager.setCookie(url, "$name=; Max-Age=0; Path=/; Secure")
          cookieManager.setCookie(
            url,
            "$name=; Max-Age=0; Path=/; Domain=.douyu.com; Secure",
          )
        }
      }
    }
    runCatching { cookieManager.flush() }
  }

  private companion object {
    const val DOUYU_WEBVIEW_PROFILE = "dtv_douyu_login"

    val DOUYU_COOKIE_URLS = listOf(
      "https://www.douyu.com",
      "https://m.douyu.com",
      "https://passport.douyu.com",
    )

    val DOUYU_COOKIE_NAMES = setOf(
      "acf_auth",
      "acf_jwt_token",
      "acf_uid",
      "acf_stk",
      "acf_username",
      "acf_nickname",
      "m_uid",
      "m_stk",
      "m_did",
      "m_username",
      "m_nickname",
      "dy_auth",
      "dy_did",
      "acf_did",
    )
  }
}
