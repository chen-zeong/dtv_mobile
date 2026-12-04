package dtv.mobile.platform.douyu

/**
 * 斗鱼取流只认桌面 H5 的 acf_* 会话（移动 H5 的 m_* 实测无法解锁原画）。
 *
 * dy_auth 是桌面 Web 会话，和 acf_* 混发会被边缘节点 403；
 * dy_did / acf_did 必须与签名里的 did 一致，所以由调用方按 did 重新生成；
 * LTP0 是 passport 续期密钥，不能发给业务接口。
 */
internal object DouyuCookieHeader {
  private const val AUTH_NAME = "acf_auth"
  private const val JWT_NAME = "acf_jwt_token"
  private val droppedNames = setOf("dy_did", "acf_did", "dy_auth", "ltp0")

  fun parse(header: String?): Map<String, String> {
    if (header.isNullOrBlank()) return emptyMap()
    val result = linkedMapOf<String, String>()
    header.split(';').forEach { segment ->
      val trimmed = segment.trim()
      val index = trimmed.indexOf('=')
      if (index <= 0) return@forEach
      val name = trimmed.substring(0, index).trim()
      val value = trimmed.substring(index + 1).trim()
      if (name.isNotEmpty() && value.isNotEmpty()) result[name] = value
    }
    return result
  }

  fun sanitize(header: String?, did: String? = null): String {
    val pairs = parse(header).entries
      .filter { (name, _) ->
        name.startsWith("acf_", ignoreCase = true) && name.lowercase() !in droppedNames
      }
      .map { (name, value) -> name to value }
      .toMutableList()

    if (did != null) {
      pairs += "dy_did" to did
      pairs += "acf_did" to did
    }

    return pairs.joinToString("; ") { (name, value) -> "$name=$value" }
  }

  fun isLoggedIn(header: String?): Boolean {
    val pairs = parse(header)
    return !pairs[AUTH_NAME].isNullOrBlank() && !pairs[JWT_NAME].isNullOrBlank()
  }
}
