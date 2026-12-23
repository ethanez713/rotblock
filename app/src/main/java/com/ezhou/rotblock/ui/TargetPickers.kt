package com.ezhou.rotblock.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ezhou.rotblock.block.FeedRegistry
import com.ezhou.rotblock.browser.WebMatcher
import com.ezhou.rotblock.policy.Policy
import com.ezhou.rotblock.policy.TargetKind

@Composable
internal fun AppPicker(existing: Set<String>, onPick: (Chosen) -> Unit) {
    var query by remember { mutableStateOf("") }
    val apps = rememberLaunchableApps()
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps else apps.filter { it.label.contains(query, ignoreCase = true) }
    }

    Column(Modifier.padding(horizontal = 20.dp).heightIn(max = 520.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search apps") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(filtered, key = { it.packageName }) { app ->
                val already = Policy.targetId(TargetKind.APP, app.packageName) in existing
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !already) {
                            onPick(Chosen(TargetKind.APP, app.packageName, app.label))
                        }
                        .padding(vertical = 10.dp),
                ) {
                    app.icon?.let {
                        Image(bitmap = it, contentDescription = null, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.width(14.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.bodyLarge)
                        if (already) {
                            Text(
                                "Already has a policy",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val WEBSITE_SUGGESTIONS = listOf(
    "reddit.com" to "Reddit",
    "youtube.com/shorts" to "YouTube Shorts (web)",
    "x.com" to "X",
    "news.ycombinator.com" to "Hacker News",
    "instagram.com" to "Instagram (web)",
)

@Composable
internal fun WebsitePicker(existing: Set<String>, onPick: (Chosen) -> Unit) {
    var text by remember { mutableStateOf("") }
    fun isTaken(rule: String) =
        Policy.targetId(TargetKind.WEBSITE, WebMatcher.canonicalRule(rule)) in existing
    val problem = when {
        text.isBlank() -> null
        isTaken(text) -> "That one already has a policy."
        else -> WebMatcher.ruleProblem(text)
    }

    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Domain, path, or kw:word") },
            placeholder = { Text("youtube.com/shorts") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        if (problem != null) {
            Text(
                problem,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else {
            Hint("A domain covers its subdomains; a path narrows it. Browsers only, not in-app webviews.")
        }

        Spacer(Modifier.height(16.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(
                onClick = { onPick(Chosen(TargetKind.WEBSITE, text.trim(), text.trim())) },
                enabled = text.isNotBlank() && problem == null,
            ) { Text("Continue") }
        }

        Spacer(Modifier.height(20.dp))
        Text("Common ones", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        WEBSITE_SUGGESTIONS.forEach { (matcher, label) ->
            val already = isTaken(matcher)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !already) { onPick(Chosen(TargetKind.WEBSITE, matcher, label)) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TargetAvatar(TargetKind.WEBSITE, matcher, label, size = 36.dp)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (already) "Already has a policy" else matcher,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun FeedPicker(existing: Set<String>, onPick: (Chosen) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
        Text(
            "Block the short-form feed inside an app, leaving the rest usable.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        FeedRegistry.specs.forEach { spec ->
            val already = Policy.targetId(TargetKind.FEED, spec.key) in existing
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !already) {
                        onPick(Chosen(TargetKind.FEED, spec.key, spec.label))
                    }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TargetAvatar(TargetKind.FEED, spec.key, spec.label, size = 36.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(spec.label, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (already) "Already has a policy" else spec.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Hint("Detection reads the app's layout, so an app update can break it — it fails open.")
    }
}
