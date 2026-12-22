package org.sherlockproject.android.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.getWorkInfosForUniqueWorkFlow
import org.sherlockproject.android.data.InvestigationEntity
import org.sherlockproject.android.data.ProbeResultEntity
import org.sherlockproject.android.worker.SearchWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun InvestigationScreen(viewModel: InvestigationViewModel) {
    val context = LocalContext.current
    val investigations by viewModel.investigations.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
    var usernames by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("ALL") }
    val selected = investigations.firstOrNull { it.id == viewModel.selectedInvestigationId }
        ?: investigations.firstOrNull()
    LaunchedEffect(selected?.id) { selected?.let { viewModel.select(it.id) } }
    val workState by selected?.let { id ->
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(id.id)
            .collectAsState(initial = emptyList())
    } ?: remember { mutableStateOf(emptyList<WorkInfo>()) }
    val active = workState.any { !it.state.isFinished }

    fun writeReport(uri: Uri?, format: String) {
        if (uri != null && selected != null) {
            val text = ReportExporter.render(format, selected, results)
            runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(text) }
                    ?: error("Unable to open the selected document.")
            }.onFailure {
                Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
    val createText = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        writeReport(it, "txt")
    }
    val createCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
        writeReport(it, "csv")
    }
    val createJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        writeReport(it, "json")
    }
    val createHtml = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) {
        writeReport(it, "html")
    }

    Column(
        modifier = Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("SHERLOCK", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text("Username investigation", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Search public profile URLs across ${viewModel.siteCount} site definitions.")

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Start an investigation", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = usernames,
                    onValueChange = { usernames = it; error = null },
                    label = { Text("Username(s)") },
                    placeholder = { Text("Enter one per line or separate with commas") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    ReportExporter.IDENTIFICATION_WARNING,
                    style = MaterialTheme.typography.bodySmall
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(onClick = { error = viewModel.startSearch(usernames) }) {
                        Text("Search")
                    }
                    OutlinedButton(onClick = { showSettings = !showSettings }) {
                        Text(if (showSettings) "Hide settings" else "Settings")
                    }
                    if (active && selected != null) {
                        OutlinedButton(onClick = { viewModel.cancel(selected.id) }) { Text("Cancel") }
                    }
                }
            }
        }

        if (showSettings) {
            SettingsCard(viewModel, darkTheme)
        }

        selected?.let { investigation ->
            InvestigationProgress(investigation, workState, viewModel.siteCount)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("txt", "csv", "json", "html").forEach { format ->
                    OutlinedButton(
                        onClick = {
                            val name = "sherlock-${investigation.id.take(8)}.$format"
                            when (format) {
                                "csv" -> createCsv.launch(name)
                                "json" -> createJson.launch(name)
                                "html" -> createHtml.launch(name)
                                else -> createText.launch(name)
                            }
                        }
                    ) { Text(format.uppercase()) }
                }
            }
        }

        if (investigations.isNotEmpty()) {
            Text("Investigation history", style = MaterialTheme.typography.titleLarge)
            LazyColumn(modifier = Modifier.height(220.dp)) {
                items(investigations, key = { it.id }) { investigation ->
                    OutlinedButton(
                        onClick = { viewModel.select(investigation.id) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "${investigation.usernames} · ${investigation.state} · ${investigation.checkedCount} checked",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            OutlinedButton(onClick = { viewModel.clearHistory() }) { Text("Delete all local history") }
        }

        if (selected != null) {
            Text("Results (${results.size})", style = MaterialTheme.typography.titleLarge)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf("ALL", "FOUND", "NOT_FOUND", "ERROR", "INCONCLUSIVE").forEach { status ->
                    FilterChip(selected = filter == status, onClick = { filter = status }, label = {
                        Text(status.replace('_', ' ').lowercase().replaceFirstChar(Char::uppercase))
                    })
                }
            }
            val visibleResults = if (filter == "ALL") results else results.filter { it.status == filter }
            LazyColumn(modifier = Modifier.height(480.dp)) {
                items(
                    visibleResults,
                    key = { "${it.investigationId}:${it.username}:${it.siteName}" }
                ) { result -> ResultCard(result) }
            }
        }

        Text(
            "Searches query public websites directly. Respect each site's terms and rate limits. " +
                "No usernames or reports are sent to a Sherlock server.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun InvestigationProgress(
    investigation: InvestigationEntity,
    workInfo: List<WorkInfo>,
    siteCount: Int
) {
    val progress = workInfo.firstOrNull { !it.state.isFinished }?.progress
    val checked = progress?.getInt(SearchWorker.KEY_CHECKED, investigation.checkedCount)
        ?: investigation.checkedCount
    val total = progress?.getInt(SearchWorker.KEY_TOTAL, 0) ?: 0
    val usernameIndex = progress?.getInt(SearchWorker.KEY_USERNAME_INDEX, -1) ?: -1
    val usernameCount = progress?.getInt(SearchWorker.KEY_USERNAME_COUNT, 0) ?: 0
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Progress · ${investigation.state}", style = MaterialTheme.typography.titleMedium)
            if (usernameIndex >= 0 && usernameCount > 0) {
                Text("Username ${usernameIndex + 1} of $usernameCount")
            }
            Text("$checked / ${if (total > 0) total else "-"} site checks · ${investigation.foundCount} found · ${investigation.errorCount} errors")
            if (total > 0) LinearProgressIndicator(progress = { (checked.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text("${siteCount} site definitions available", style = MaterialTheme.typography.bodySmall)
            workInfo.firstOrNull { it.state == WorkInfo.State.FAILED }
                ?.outputData?.getString(SearchWorker.KEY_ERROR)
                ?.let { Text("Search failed: $it", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun SettingsCard(viewModel: InvestigationViewModel, darkTheme: Boolean) {
    var timeout by rememberSaveable { mutableStateOf(viewModel.settings.timeoutSeconds.toString()) }
    var concurrency by rememberSaveable { mutableStateOf(viewModel.settings.maxConcurrentRequests.toString()) }
    var delay by rememberSaveable { mutableStateOf(viewModel.settings.delayMillis.toString()) }
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Search settings", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                timeout,
                { timeout = it; it.toIntOrNull()?.let { n -> viewModel.updateSetting("timeout", n) } },
                label = { Text("Timeout (seconds)") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                concurrency,
                { concurrency = it; it.toIntOrNull()?.let { n -> viewModel.updateSetting("concurrency", n) } },
                label = { Text("Concurrent requests (max 20)") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                delay,
                { delay = it; it.toLongOrNull()?.let(viewModel::updateDelay) },
                label = { Text("Delay between requests (ms)") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(onClick = viewModel::toggleTheme) {
                Text(if (darkTheme) "Switch to light theme" else "Switch to dark theme")
            }
        }
    }
}

@Composable
private fun ResultCard(result: ProbeResultEntity) {
    val context = LocalContext.current
    val statusColor = when (result.status) {
        "FOUND" -> MaterialTheme.colorScheme.primary
        "NOT_FOUND", "INVALID_USERNAME" -> MaterialTheme.colorScheme.tertiary
        "ERROR" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondary
    }
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(result.siteName, fontWeight = FontWeight.SemiBold)
            Text(result.status.replace('_', ' '), color = statusColor, fontWeight = FontWeight.Medium)
            Text("Username: ${result.username}")
            Text("HTTP: ${result.httpStatus ?: "-"}")
            Text(
                "Searched: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(result.searchedAt))}",
                style = MaterialTheme.typography.bodySmall
            )
            result.details?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            OutlinedButton(onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(result.profileUrl)))
                }.onFailure {
                    Toast.makeText(context, "Unable to open profile URL.", Toast.LENGTH_SHORT).show()
                }
            }) { Text(result.profileUrl) }
        }
    }
}
