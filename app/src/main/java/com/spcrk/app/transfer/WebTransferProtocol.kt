package com.spcrk.app.transfer

import com.spcrk.app.crypto.CryptoBox
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import org.json.JSONObject

/**
 * 網頁下載模式（純 Kotlin，可單元測試）。
 *
 * 手機端跑 HTTPS 伺服器，另一個裝置用瀏覽器開 `https://<手機IP>:45901/`，
 * 輸入**同一組 10 位配對碼**；瀏覽器用 WebCrypto：
 *
 * ```
 * PBKDF2-HMAC-SHA256(配對碼, 隨機 salt, 120000 次)
 *   → AES-256 金鑰
 *   → 每個分塊獨立 AES-256-GCM 解密（ECB 的 tag 驗證失敗就代表碼不對）
 * ```
 *
 * 伺服器只送出密文；配對碼不會離開瀏覽器，也不需要傳給手機。
 * 每個分塊的格式與 App 內傳輸相同：`[ver=1][12B IV][ciphertext + 16B tag]`。
 */
object WebTransferProtocol {

    const val DEFAULT_PORT = 45901
    const val CHUNK_SIZE = 1 shl 20
    const val KDF_ITERATIONS = 120_000
    const val SALT_SIZE = 16

    data class Manifest(
        val name: String,
        val size: Long,
        val chunkSize: Int,
        val chunks: Int,
        val iterations: Int,
        val saltBase64: String,
        val sha256: String
    ) {
        fun toJson(): String = JSONObject().apply {
            put("v", 1)
            put("name", name)
            put("size", size)
            put("chunkSize", chunkSize)
            put("chunks", chunks)
            put("iterations", iterations)
            put("salt", saltBase64)
            put("sha256", sha256)
        }.toString()
    }

    fun newSalt(random: SecureRandom = SecureRandom()): ByteArray =
        ByteArray(SALT_SIZE).also { random.nextBytes(it) }

    fun deriveKey(code: String, salt: ByteArray, iterations: Int = KDF_ITERATIONS): ByteArray {
        require(salt.size >= 16) { "salt too short" }
        require(iterations >= 10_000) { "iteration count too low" }
        val spec = PBEKeySpec(code.toCharArray(), salt, iterations, CryptoBox.KEY_SIZE_BYTES * 8)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun encodeSalt(salt: ByteArray): String = Base64.getEncoder().encodeToString(salt)

    fun chunkCount(size: Long, chunkSize: Int = CHUNK_SIZE): Int {
        if (size <= 0L) return 0
        return ((size + chunkSize - 1) / chunkSize).toInt()
    }

    /** 每個分塊各自 AES-256-GCM 加密（隨機 IV，帶 GCM tag）。 */
    fun sealChunk(key: ByteArray, plaintext: ByteArray): ByteArray = CryptoBox.encrypt(key, plaintext)

    /**
     * 瀏覽器端頁面（自包含 HTML + JS，無外部資源）。
     *
     * 沒有使用 JS 樣板字串（避免 `$` 與 Kotlin 字串樣板衝突），全部用字串串接。
     */
    fun htmlPage(): String = PAGE

    private val PAGE: String = """
<!doctype html>
<html lang="zh-Hant">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Sparck 檔案下載</title>
<style>
  body { font-family: -apple-system, "Segoe UI", Roboto, "Noto Sans TC", sans-serif; margin: 0; padding: 24px;
         background: #0f1620; color: #e6edf3; }
  .card { max-width: 520px; margin: 0 auto; background: #161d27; border: 1px solid #2b3543;
          border-radius: 14px; padding: 20px; }
  h1 { font-size: 18px; margin: 0 0 6px; }
  .muted { color: #8b98a9; font-size: 13px; }
  .name { word-break: break-all; font-weight: 600; margin: 14px 0 4px; }
  input { width: 100%; box-sizing: border-box; margin-top: 12px; padding: 12px; font-size: 20px;
          letter-spacing: 6px; text-align: center; border-radius: 10px; border: 1px solid #2b3543;
          background: #0f1620; color: #e6edf3; }
  button { width: 100%; margin-top: 12px; padding: 12px; font-size: 15px; border: 0; border-radius: 10px;
           background: #2f81f7; color: white; font-weight: 600; }
  button:disabled { opacity: .5; }
  .bar { height: 8px; background: #0f1620; border-radius: 99px; overflow: hidden; margin-top: 14px; }
  .fill { height: 100%; width: 0; background: #2f81f7; transition: width .15s; }
  .status { margin-top: 10px; font-size: 13px; color: #8b98a9; white-space: pre-wrap; }
  .warn { margin-top: 14px; padding: 10px; border-radius: 10px; background: #2a2113; color: #d4a72c;
          font-size: 12px; line-height: 1.5; }
</style>
</head>
<body>
<div class="card">
  <h1>Sparck 檔案下載</h1>
  <div class="muted">同一 Wi-Fi 下由手機直接傳送；內容以配對碼派生的 AES-256-GCM 加密。</div>
  <div class="name" id="fileName">正在取得檔案資訊…</div>
  <div class="muted" id="fileSize"></div>
  <input id="code" inputmode="numeric" maxlength="10" autocomplete="one-time-code" placeholder="輸入 10 位配對碼">
  <button id="go">下載並解密</button>
  <div class="bar"><div class="fill" id="fill"></div></div>
  <div class="status" id="status"></div>
  <div class="warn">手機使用自簽憑證，瀏覽器可能顯示「不安全」。請按「進階 → 繼續前往」；
    內容仍由 AES-256-GCM 保護，沒有配對碼無法解密。</div>
</div>
<script>
(function () {
  var fileNameEl = document.getElementById('fileName');
  var fileSizeEl = document.getElementById('fileSize');
  var codeEl = document.getElementById('code');
  var goEl = document.getElementById('go');
  var fillEl = document.getElementById('fill');
  var statusEl = document.getElementById('status');
  var manifest = null;

  function fmt(n) {
    if (n < 1024) return n + ' B';
    if (n < 1048576) return (n / 1024).toFixed(1) + ' KB';
    if (n < 1073741824) return (n / 1048576).toFixed(1) + ' MB';
    return (n / 1073741824).toFixed(2) + ' GB';
  }
  function b64(s) {
    var raw = atob(s);
    var out = new Uint8Array(raw.length);
    for (var i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
    return out;
  }
  function setStatus(t) { statusEl.textContent = t; }

  if (!window.crypto || !window.crypto.subtle) {
    setStatus('此瀏覽器不支援 WebCrypto；請改用 Chrome / Edge / Firefox / Safari 開啟。');
    goEl.disabled = true;
  }

  fetch('manifest', { cache: 'no-store' }).then(function (r) {
    if (!r.ok) throw new Error('HTTP ' + r.status);
    return r.json();
  }).then(function (m) {
    manifest = m;
    fileNameEl.textContent = m.name;
    fileSizeEl.textContent = fmt(m.size) + ' · ' + m.chunks + ' 個加密分塊';
  }).catch(function (e) {
    fileNameEl.textContent = '無法取得檔案資訊';
    setStatus(String(e));
  });

  goEl.addEventListener('click', async function () {
    if (!manifest) return;
    var code = (codeEl.value || '').trim();
    if (!/^[0-9]{10}$/.test(code)) { setStatus('配對碼必須是 10 位數字。'); return; }

    goEl.disabled = true;
    codeEl.disabled = true;
    try {
      setStatus('派生金鑰中（PBKDF2-HMAC-SHA256，' + manifest.iterations + ' 次）…');
      var material = await crypto.subtle.importKey(
        'raw', new TextEncoder().encode(code), 'PBKDF2', false, ['deriveKey']);
      var key = await crypto.subtle.deriveKey(
        { name: 'PBKDF2', salt: b64(manifest.salt), iterations: manifest.iterations, hash: 'SHA-256' },
        material, { name: 'AES-GCM', length: 256 }, false, ['decrypt']);

      var parts = [];
      var received = 0;
      for (var i = 0; i < manifest.chunks; i++) {
        var resp = await fetch('chunk?i=' + i, { cache: 'no-store' });
        if (!resp.ok) throw new Error('HTTP ' + resp.status);
        var buf = new Uint8Array(await resp.arrayBuffer());
        if (buf[0] !== 1) throw new Error('封包版本不符');
        var iv = buf.slice(1, 13);
        var ciphertext = buf.slice(13);
        var plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: iv, tagLength: 128 }, key, ciphertext);
        parts.push(new Uint8Array(plain));
        received += plain.byteLength;
        fillEl.style.width = Math.min(100, Math.floor(received * 100 / manifest.size)) + '%';
        setStatus('已解密 ' + fmt(received) + ' / ' + fmt(manifest.size));
      }
      if (received !== manifest.size) throw new Error('檔案大小不符（' + received + ' != ' + manifest.size + '）');

      // 整檔 SHA-256 驗證：確認「解密後」的內容與伺服器上的原始檔案完全一致
      setStatus('驗證完整性（SHA-256）…');
      var blob = new Blob(parts, { type: 'application/octet-stream' });
      var digestBuf = await crypto.subtle.digest('SHA-256', await blob.arrayBuffer());
      var digestHex = Array.from(new Uint8Array(digestBuf)).map(function (b) {
        return ('0' + b.toString(16)).slice(-2);
      }).join('');
      if (manifest.sha256 && digestHex.toLowerCase() !== String(manifest.sha256).toLowerCase()) {
        throw new Error('SHA-256 校驗失敗：解密後內容與原始檔案不符');
      }

      var url = URL.createObjectURL(blob);
      var a = document.createElement('a');
      a.href = url;
      a.download = manifest.name;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(function () { URL.revokeObjectURL(url); }, 30000);
      setStatus('完成，已開始儲存檔案（SHA-256 已驗證）。');
      fetch('done', { cache: 'no-store' }).catch(function () {});
    } catch (err) {
      setStatus('失敗：' + String(err) + '（配對碼錯誤，或傳輸被中斷）');
      goEl.disabled = false;
      codeEl.disabled = false;
    }
  });
})();
</script>
</body>
</html>
""".trimIndent()
}
