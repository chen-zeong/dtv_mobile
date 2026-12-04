package dtv.mobile.platform.douyu

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DouyuCookieHeaderTest {
  @Test
  fun sanitizeKeepsOnlyDesktopH5FieldsAndRewritesDid() {
    val raw = listOf(
      "dy_auth=web-session",
      "acf_auth=A",
      "acf_jwt_token=J",
      "acf_uid=42",
      "acf_did=old-browser-did",
      "m_uid=43",
      "m_stk=S",
      "dy_did=old-browser-did",
      "LTP0=renewal-secret",
    ).joinToString("; ")

    val result = DouyuCookieHeader.parse(DouyuCookieHeader.sanitize(raw, "fixed-did"))

    assertEquals("A", result["acf_auth"])
    assertEquals("J", result["acf_jwt_token"])
    assertEquals("42", result["acf_uid"])
    assertEquals("fixed-did", result["dy_did"])
    assertEquals("fixed-did", result["acf_did"])
    assertFalse(result.containsKey("dy_auth"))
    assertFalse(result.containsKey("LTP0"))
    assertFalse(result.containsKey("m_uid"))
    assertFalse(result.containsKey("m_stk"))
  }

  @Test
  fun sanitizeWithoutDidLeavesDeviceFieldsOut() {
    val raw = "acf_auth=A; acf_jwt_token=J; acf_did=browser"

    val result = DouyuCookieHeader.parse(DouyuCookieHeader.sanitize(raw))

    assertEquals("A", result["acf_auth"])
    assertFalse(result.containsKey("acf_did"))
    assertFalse(result.containsKey("dy_did"))
  }

  @Test
  fun isLoggedInRequiresDesktopH5Tokens() {
    assertTrue(DouyuCookieHeader.isLoggedIn("acf_auth=A; acf_jwt_token=J"))
    assertFalse(DouyuCookieHeader.isLoggedIn("acf_auth=A"))
    assertFalse(DouyuCookieHeader.isLoggedIn("m_uid=42; m_stk=S"))
    assertFalse(DouyuCookieHeader.isLoggedIn("dy_auth=web"))
    assertFalse(DouyuCookieHeader.isLoggedIn(null))
  }
}
