package com.example.quickkeys

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.quickkeys.ai.AiKeyStore
import com.example.quickkeys.ai.AiResult
import com.example.quickkeys.ai.GeminiClient
import com.example.quickkeys.ui.theme.QuickKeysTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Ultra-fast native floating search popup (no slow WebView/Chromium startup).
 * - Instant live Google autocomplete suggestions (~100 ms)
 * - Fast concise answer via connected Gemini AI or free Wikipedia/DuckDuckGo fallback
 * - 1-tap "Copy" or "Open Google" in the phone's warmed browser
 */
class QuickSearchActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val initialQuery = intent?.getStringExtra(EXTRA_QUERY)?.trim().orEmpty()
    val apiKey = AiKeyStore(this).getKey()

    setContent {
      QuickKeysTheme {
        QuickSearchOverlay(
          initialQuery = initialQuery,
          geminiApiKey = apiKey,
          onCopyText = { text -> copyToClipboard(text) },
          onOpenGoogle = { q -> openGoogleInBrowser(q) },
          onClose = { finish() },
        )
      }
    }
  }

  private fun copyToClipboard(text: String) {
    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Quick search result", text))
    Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
  }

  private fun openGoogleInBrowser(query: String) {
    val url = if (query.isNotBlank()) {
      "https://www.google.com/search?q=${Uri.encode(query.trim())}"
    } else {
      "https://www.google.com/"
    }
    try {
      startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
      finish()
    } catch (_: Exception) {
      Toast.makeText(this, "No browser found", Toast.LENGTH_SHORT).show()
    }
  }

  companion object {
    const val EXTRA_QUERY = "extra_query"
  }
}

private data class QuickAnswer(
  val source: String,
  val text: String,
)

@Composable
private fun QuickSearchOverlay(
  initialQuery: String,
  geminiApiKey: String?,
  onCopyText: (String) -> Unit,
  onOpenGoogle: (String) -> Unit,
  onClose: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  var query by remember { mutableStateOf(initialQuery) }
  var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
  var answer by remember { mutableStateOf<QuickAnswer?>(null) }
  var isLoadingAnswer by remember { mutableStateOf(false) }
  var suggestJob by remember { mutableStateOf<Job?>(null) }
  var answerJob by remember { mutableStateOf<Job?>(null) }

  fun fetchAnswer(targetQuery: String) {
    val clean = targetQuery.trim()
    if (clean.isEmpty()) return
    answerJob?.cancel()
    isLoadingAnswer = true
    answer = null
    answerJob = scope.launch {
      val result = withContext(Dispatchers.IO) {
        lookupQuickAnswer(clean, geminiApiKey)
      }
      isLoadingAnswer = false
      answer = result
    }
  }

  fun scheduleSuggestions(targetQuery: String) {
    val clean = targetQuery.trim()
    suggestJob?.cancel()
    if (clean.length < 2) {
      suggestions = emptyList()
      return
    }
    suggestJob = scope.launch {
      delay(90L)
      val list = withContext(Dispatchers.IO) { fetchGoogleSuggestions(clean) }
      suggestions = list
    }
  }

  LaunchedEffect(initialQuery) {
    if (initialQuery.isNotBlank()) {
      scheduleSuggestions(initialQuery)
      fetchAnswer(initialQuery)
    }
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black.copy(alpha = 0.28f))
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClose,
      )
      .imePadding(),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      modifier = Modifier
        .fillMaxWidth(0.92f)
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = {},
        ),
      shape = RoundedCornerShape(22.dp),
      tonalElevation = 8.dp,
      shadowElevation = 16.dp,
      color = MaterialTheme.colorScheme.surface,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
            value = query,
            onValueChange = {
              query = it
              scheduleSuggestions(it)
            },
            modifier = Modifier.weight(1f),
            placeholder = { Text("Quick search…") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { fetchAnswer(query) }),
            trailingIcon = {
              IconButton(onClick = { fetchAnswer(query) }) {
                Icon(
                  painter = painterResource(R.drawable.ic_search),
                  contentDescription = "Search",
                  modifier = Modifier.size(20.dp),
                )
              }
            },
          )
          Spacer(modifier = Modifier.width(4.dp))
          IconButton(onClick = onClose) {
            Icon(
              painter = painterResource(R.drawable.ic_close),
              contentDescription = "Close",
              modifier = Modifier.size(20.dp),
            )
          }
        }

        if (isLoadingAnswer) {
          LinearProgressIndicator(
            modifier = Modifier
              .fillMaxWidth()
              .height(2.5.dp),
          )
        }

        answer?.let { ans ->
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 180.dp)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Text(
                text = ans.source,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = ans.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        if (suggestions.isNotEmpty()) {
          Column(modifier = Modifier.fillMaxWidth()) {
            suggestions.take(4).forEachIndexed { index, item ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable {
                    query = item
                    suggestions = emptyList()
                    fetchAnswer(item)
                  }
                  .padding(horizontal = 6.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  painter = painterResource(R.drawable.ic_search),
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text = item,
                  style = MaterialTheme.typography.bodyMedium,
                  maxLines = 1,
                  modifier = Modifier.weight(1f),
                )
              }
              if (index < minOf(suggestions.lastIndex, 3)) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
              }
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (answer != null) {
            OutlinedButton(
              onClick = { onCopyText(answer!!.text) },
              modifier = Modifier.weight(1f),
            ) {
              Text("Copy")
            }
          }
          Button(
            onClick = { onOpenGoogle(query) },
            modifier = Modifier.weight(1.2f),
          ) {
            Text("Google ↗")
          }
          OutlinedButton(onClick = onClose) {
            Text("Done")
          }
        }
      }
    }
  }
}

private fun fetchGoogleSuggestions(query: String): List<String> {
  var conn: HttpURLConnection? = null
  return try {
    val url = URL("https://suggestqueries.google.com/complete/search?client=firefox&q=${Uri.encode(query)}")
    conn = (url.openConnection() as HttpURLConnection).apply {
      connectTimeout = 3000
      readTimeout = 3000
      requestMethod = "GET"
    }
    if (conn.responseCode !in 200..299) return emptyList()
    val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
    val arr = JSONArray(body).optJSONArray(1) ?: return emptyList()
    buildList {
      for (i in 0 until arr.length()) {
        val s = arr.optString(i).trim()
        if (s.isNotEmpty()) add(s)
      }
    }
  } catch (_: Exception) {
    emptyList()
  } finally {
    conn?.disconnect()
  }
}

private fun lookupQuickAnswer(query: String, geminiApiKey: String?): QuickAnswer? {
  // 1. Free ultra-fast DuckDuckGo Instant Answer API (~200 ms)
  fetchDuckDuckGoAnswer(query)?.let { return it }

  // 2. If Gemini AI is connected, return a crisp 2-3 line answer (~0.8 s)
  if (!geminiApiKey.isNullOrBlank()) {
    val res = GeminiClient.answerQuickQuestion(geminiApiKey, query)
    if (res is AiResult.Success) {
      return QuickAnswer("Quick Answer (Gemini)", res.text)
    }
  }

  // 3. Free Wikipedia summary fallback
  fetchWikipediaSummary(query)?.let { return it }

  return QuickAnswer("Quick Search", "Tap \"Google ↗\" for full web results.")
}

private fun fetchDuckDuckGoAnswer(query: String): QuickAnswer? {
  var conn: HttpURLConnection? = null
  return try {
    val url = URL("https://api.duckduckgo.com/?q=${Uri.encode(query)}&format=json&no_html=1&skip_disambig=1")
    conn = (url.openConnection() as HttpURLConnection).apply {
      connectTimeout = 2500
      readTimeout = 2500
      requestMethod = "GET"
    }
    if (conn.responseCode !in 200..299) return null
    val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
    val json = JSONObject(body)
    val answer = json.optString("Answer").trim()
    if (answer.isNotEmpty()) return QuickAnswer("Instant Answer", answer)
    val abstract = json.optString("AbstractText").trim()
    if (abstract.isNotEmpty()) {
      val source = json.optString("AbstractSource").ifBlank { "Summary" }
      return QuickAnswer(source, abstract.take(320))
    }
    null
  } catch (_: Exception) {
    null
  } finally {
    conn?.disconnect()
  }
}

private fun fetchWikipediaSummary(query: String): QuickAnswer? {
  var conn: HttpURLConnection? = null
  return try {
    val slug = Uri.encode(query.trim().replace(" ", "_"))
    val url = URL("https://en.wikipedia.org/api/rest_v1/page/summary/$slug")
    conn = (url.openConnection() as HttpURLConnection).apply {
      connectTimeout = 2500
      readTimeout = 2500
      requestMethod = "GET"
      setRequestProperty("User-Agent", "QuickKeys/1.0")
    }
    if (conn.responseCode !in 200..299) return null
    val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
    val extract = JSONObject(body).optString("extract").trim()
    if (extract.isNotEmpty()) QuickAnswer("Wikipedia", extract.take(320)) else null
  } catch (_: Exception) {
    null
  } finally {
    conn?.disconnect()
  }
}
