package org.fdroid.ui.xodos

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fdroid.BuildConfig
import org.fdroid.R
import org.fdroid.ui.utils.openUriSafe

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun XodosScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(title) },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Default.ArrowBack, stringResource(R.string.back))
          }
        },
      )
    }
  ) { padding ->
    Column(
      verticalArrangement = spacedBy(12.dp),
      modifier =
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
      content()
    }
  }
}

@Composable
private fun Field(value: String, label: String, onChange: (String) -> Unit) {
  OutlinedTextField(value, onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
}

@Composable
fun ProjectsScreen(onBack: () -> Unit) {
  val context = LocalContext.current
  val uriHandler = LocalUriHandler.current
  var projects by remember { mutableStateOf(emptyList<Project>()) }
  var query by remember { mutableStateOf("") }
  var status by remember { mutableStateOf("Cargando…") }
  var reload by remember { mutableStateOf(0) }

  LaunchedEffect(reload) {
    status = "Cargando…"
    status =
      runCatching {
          projects =
            withContext(Dispatchers.IO) { GitHubProjects(BuildConfig.PROJECTS_REPO).list() }
          if (projects.isEmpty()) "Todavía no hay proyectos." else ""
        }
        .getOrElse { "No se pudo cargar: ${it.message}" }
  }

  XodosScaffold(stringResource(R.string.xodos_projects), onBack) {
    Field(query, "Buscar proyecto") { query = it }
    TextButton(onClick = { reload++ }) { Text("Actualizar") }
    if (status.isNotEmpty()) Text(status)
    projects
      .filter { it.name.contains(query, ignoreCase = true) }
      .forEach { p ->
        Card(Modifier.fillMaxWidth()) {
          Column(Modifier.padding(16.dp), verticalArrangement = spacedBy(4.dp)) {
            Text(p.name, style = MaterialTheme.typography.titleMedium)
            if (p.description.isNotBlank()) Text(p.description)
            Text(
              "${p.fileName} · ${"%.1f".format(p.sizeMb)} MB · ${p.downloads} descargas",
              style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = spacedBy(8.dp)) {
              Button(onClick = { uriHandler.openUriSafe(p.url) }) { Text("Descargar") }
              TextButton(
                onClick = {
                  val send =
                    Intent(Intent.ACTION_SEND)
                      .setType("text/plain")
                      .putExtra(Intent.EXTRA_TEXT, "${p.name}: ${p.url}")
                  context.startActivity(Intent.createChooser(send, null))
                }
              ) {
                Text("Compartir")
              }
            }
          }
        }
      }
  }
}

@Composable
fun AdminScreen(onBack: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  // The token stays in memory only and is never written to disk.
  var token by remember { mutableStateOf("") }
  var github by remember { mutableStateOf<GitHubProjects?>(null) }
  var projects by remember { mutableStateOf(emptyList<Project>()) }
  var name by remember { mutableStateOf("") }
  var description by remember { mutableStateOf("") }
  var file by remember { mutableStateOf<Uri?>(null) }
  var toDelete by remember { mutableStateOf<Project?>(null) }
  var busy by remember { mutableStateOf(false) }
  var status by remember { mutableStateOf("") }
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file = it }

  fun run(done: String, block: () -> Unit) {
    scope.launch {
      busy = true
      status =
        runCatching {
            withContext(Dispatchers.IO) { block() }
            done
          }
          .getOrElse { "Error: ${it.message}" }
      busy = false
    }
  }

  XodosScaffold(stringResource(R.string.xodos_admin), onBack) {
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status.isNotEmpty()) Text(status)
    val admin = github
    if (admin == null) {
      Text("Entra con un token de GitHub con permiso de escritura en ${BuildConfig.PROJECTS_REPO}")
      OutlinedTextField(
        value = token,
        onValueChange = { token = it.trim() },
        label = { Text("Token") },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      Button(
        enabled = !busy && token.isNotEmpty(),
        onClick = {
          run("Sesión iniciada") {
            val candidate = GitHubProjects(BuildConfig.PROJECTS_REPO, token)
            check(candidate.canWrite()) { "Este token no es de un administrador" }
            projects = candidate.list()
            github = candidate
            token = ""
          }
        },
      ) {
        Text("Entrar")
      }
    } else {
      Text("Subir proyecto", style = MaterialTheme.typography.titleLarge)
      Field(name, "Nombre") { name = it }
      Field(description, "Descripción") { description = it }
      TextButton(onClick = { picker.launch(arrayOf("*/*")) }) {
        Text(file?.let { admin.displayName(context, it) } ?: "Elegir archivo (APK, ZIP…)")
      }
      Button(
        enabled = !busy && name.isNotBlank() && file != null,
        onClick = {
          val selected = file ?: return@Button
          run("Proyecto publicado") {
            admin.publish(context, name.trim(), description.trim(), selected)
            name = ""
            description = ""
            file = null
            projects = admin.list()
          }
        },
      ) {
        Text("Publicar")
      }
      Text("Publicados (${projects.size})", style = MaterialTheme.typography.titleLarge)
      projects.forEach { p ->
        Row(Modifier.fillMaxWidth()) {
          Text(p.name, Modifier.weight(1f).padding(top = 12.dp))
          TextButton(enabled = !busy, onClick = { toDelete = p }) { Text("Borrar") }
        }
      }
      TextButton(onClick = { github = null }) { Text("Cerrar sesión") }
    }
  }

  toDelete?.let { p ->
    AlertDialog(
      onDismissRequest = { toDelete = null },
      title = { Text("¿Borrar ${p.name}?") },
      confirmButton = {
        TextButton(
          onClick = {
            val admin = github ?: return@TextButton
            toDelete = null
            run("Proyecto borrado") {
              admin.delete(p)
              projects = admin.list()
            }
          }
        ) {
          Text("Borrar")
        }
      },
      dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancelar") } },
    )
  }
}
