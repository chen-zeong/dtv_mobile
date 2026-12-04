package dtv.mobile.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dtv.mobile.platform.douyu.DouyuCookieHeader
import dtv.mobile.platform.douyu.DouyuCookieStoreAndroid
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import org.json.JSONObject

// 验证码登录暂不开放，代码保留，等需要处理极验等验证时再打开。
private const val SHOW_SMS_LOGIN = false

private const val DOUYU_LOGIN_URL = "https://passport.douyu.com/"
private const val DOUYU_DESKTOP_UA =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
private val DOUYU_COOKIE_PROBE_URLS = listOf(
  "https://www.douyu.com",
  "https://m.douyu.com",
  "https://passport.douyu.com",
)

private const val JS_READ_QR = """
(function(){
  var c = document.querySelector('.js-qrcode-con canvas');
  return c ? JSON.stringify(c.toDataURL('image/png')) : '""';
})()
"""
private const val JS_REFRESH_QR = """
(function(){
  var b = document.querySelector('.js-qrcode-refresh');
  if (b) { b.click(); return 'ok'; }
  return 'missing';
})()
"""
private const val JS_SHOW_SMS = """
(function(){
  var t = document.querySelector('.js-l-stype[data-subtype="login-by-sms"]');
  if (t) { t.click(); return 'ok'; }
  return 'missing';
})()
"""

private fun jsSetValue(selector: String, value: String): String = """
(function(){
  var el = document.querySelector($selector);
  if (!el) return false;
  var d = Object.getOwnPropertyDescriptor(el.constructor.prototype, 'value');
  if (d && d.set) d.set.call(el, ${JSONObject.quote(value)}); else el.value = ${JSONObject.quote(value)};
  el.dispatchEvent(new Event('input', {bubbles:true}));
  el.dispatchEvent(new Event('change', {bubbles:true}));
  return true;
})()
"""

private fun jsSendCode(phone: String): String = """
(function(){
  var tab = document.querySelector('.js-l-stype[data-subtype="login-by-sms"]');
  if (tab) tab.click();
  if (!${jsSetValue("'input[name=\"phoneNum\"]'", phone)}) return 'phone-missing';
  var btn = document.querySelector('.js-sendvoice');
  if (!btn) return 'button-missing';
  btn.click();
  return 'ok';
})()
"""

private fun jsSubmitCode(phone: String, code: String): String = """
(function(){
  var tab = document.querySelector('.js-l-stype[data-subtype="login-by-sms"]');
  if (tab) tab.click();
  if (!${jsSetValue("'input[name=\"phoneNum\"]'", phone)}) return 'phone-missing';
  if (!${jsSetValue("'#yzphonenum'", code)}) return 'code-missing';
  var btn = document.querySelector('.loginbox-sbt');
  if (!btn) return 'button-missing';
  btn.click();
  return 'ok';
})()
"""

private fun decodeQrContent(bitmap: Bitmap): String? = runCatching {
  val width = bitmap.width
  val height = bitmap.height
  val pixels = IntArray(width * height)
  bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
  val source = RGBLuminanceSource(width, height, pixels)
  QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
}.getOrNull()

private enum class DouyuLoginTab { QR, SMS }

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun DouyuWebLoginSheet(
  onDismissRequest: () -> Unit,
  onCookieCaptured: (cookieHeader: String) -> Unit,
) {
  val context = LocalContext.current
  val store = remember { DouyuCookieStoreAndroid(context.applicationContext) }
  val profileName = remember { store.webViewProfileName() }
  val cookieManager = remember {
    store.webViewCookieManager().apply { setAcceptCookie(true) }
  }
  val json = remember { Json { isLenient = true } }

  val webView = remember(context, profileName) {
    WebView(context).apply {
      if (profileName != null) {
        runCatching { WebViewCompat.setProfile(this, profileName) }
      }
      settings.javaScriptEnabled = true
      settings.domStorageEnabled = true
      settings.userAgentString = DOUYU_DESKTOP_UA
    }
  }

  var tab by remember { mutableStateOf(DouyuLoginTab.QR) }
  var phone by remember { mutableStateOf("") }
  var code by remember { mutableStateOf("") }
  var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
  var qrContent by remember { mutableStateOf<String?>(null) }
  var status by remember { mutableStateOf("请使用斗鱼 APP 扫码，或用手机号验证码登录") }
  var lastCookie by remember { mutableStateOf<String?>(null) }
  var finished by remember { mutableStateOf(false) }

  fun refreshQr() {
    webView.evaluateJavascript(JS_READ_QR) { raw ->
      val dataUrl = runCatching { json.decodeFromString<String>(raw) }.getOrNull()
      val base64 = dataUrl?.substringAfter("base64,", "")
      if (!base64.isNullOrBlank()) {
        val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
        val bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        qrBitmap = bitmap
        qrContent = bitmap?.let(::decodeQrContent)
      }
    }
  }

  fun probeAndMaybeFinish() {
    if (finished) return
    runCatching { cookieManager.flush() }
    val merged = DOUYU_COOKIE_PROBE_URLS.mapNotNull { url ->
      cookieManager.getCookie(url)?.trim()?.takeIf { it.isNotBlank() }
    }.distinct().joinToString("; ").trim().ifBlank { null }

    if (DouyuCookieHeader.isLoggedIn(merged)) {
      finished = true
      status = "登录成功"
      onCookieCaptured(merged!!)
      onDismissRequest()
      return
    }

    if (merged != lastCookie) {
      lastCookie = merged
      val names = DouyuCookieHeader.parse(merged).keys.sorted().joinToString(", ")
      status = if (names.isEmpty()) {
        "请使用斗鱼 APP 扫码，或用手机号验证码登录"
      } else {
        "等待 acf_auth / acf_jwt_token（检测到：$names）"
      }
    }
  }

  LaunchedEffect(Unit) {
    while (true) {
      probeAndMaybeFinish()
      if (tab == DouyuLoginTab.QR && qrBitmap == null) refreshQr()
      delay(1500)
    }
  }

  LaunchedEffect(tab) {
    when (tab) {
      DouyuLoginTab.QR -> refreshQr()
      DouyuLoginTab.SMS -> webView.evaluateJavascript(JS_SHOW_SMS) { }
    }
  }

  DisposableEffect(Unit) {
    webView.webViewClient = object : WebViewClient() {
      override fun onPageFinished(view: WebView?, url: String?) {
        refreshQr()
        probeAndMaybeFinish()
      }
    }
    runCatching { cookieManager.setAcceptThirdPartyCookies(webView, true) }
    webView.loadUrl(DOUYU_LOGIN_URL)

    onDispose {
      runCatching { webView.stopLoading() }
      runCatching { webView.destroy() }
    }
  }

  ModalBottomSheet(onDismissRequest = onDismissRequest) {
    Column(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text("斗鱼登录", style = MaterialTheme.typography.titleMedium)

      if (SHOW_SMS_LOGIN) {
        PrimaryTabRow(selectedTabIndex = tab.ordinal) {
          Tab(
            selected = tab == DouyuLoginTab.QR,
            onClick = { tab = DouyuLoginTab.QR },
            text = { Text("扫码登录") },
          )
          Tab(
            selected = tab == DouyuLoginTab.SMS,
            onClick = { tab = DouyuLoginTab.SMS },
            text = { Text("验证码登录") },
          )
        }
      }

      Box(modifier = Modifier.fillMaxWidth()) {
        AndroidView(
          factory = { webView },
          modifier = Modifier.matchParentSize().alpha(0f),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          when (tab) {
        DouyuLoginTab.QR -> {
          Box(
            modifier = Modifier.fillMaxWidth().height(240.dp),
            contentAlignment = Alignment.Center,
          ) {
            val content = qrContent
            val bitmap = qrBitmap
            if (content != null || bitmap != null) {
              Box(
                modifier = Modifier
                  .size(210.dp)
                  .clip(RoundedCornerShape(12.dp))
                  .background(Color.White),
                contentAlignment = Alignment.Center,
              ) {
                if (content != null) {
                  QrCodeImage(content, Modifier.size(210.dp))
                } else if (bitmap != null) {
                  Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "斗鱼登录二维码",
                    modifier = Modifier.size(210.dp),
                  )
                }
              }
            } else {
              CircularProgressIndicator()
            }
          }
          Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TextButton(
              onClick = {
                qrBitmap = null
                qrContent = null
                webView.evaluateJavascript(JS_REFRESH_QR) { refreshQr() }
              },
            ) { Text("刷新二维码") }
          }
        }
        DouyuLoginTab.SMS -> if (SHOW_SMS_LOGIN) {
          OutlinedTextField(
            value = phone,
            onValueChange = { phone = it },
            label = { Text("手机号") },
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = code,
            onValueChange = { code = it },
            label = { Text("验证码") },
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
              onClick = { webView.evaluateJavascript(jsSendCode(phone)) { status = "已请求验证码：$it" } },
              enabled = phone.isNotBlank(),
            ) { Text("获取验证码") }
            Button(
              onClick = { webView.evaluateJavascript(jsSubmitCode(phone, code)) { status = "已提交登录：$it" } },
              enabled = phone.isNotBlank() && code.isNotBlank(),
            ) { Text("登录") }
          }
        }
          }
        }
      }

      Text(
        status,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
      )
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = onDismissRequest) { Text("关闭") }
        TextButton(onClick = { probeAndMaybeFinish() }) { Text("完成") }
      }
      Spacer(modifier = Modifier.height(12.dp))
    }
  }
}
