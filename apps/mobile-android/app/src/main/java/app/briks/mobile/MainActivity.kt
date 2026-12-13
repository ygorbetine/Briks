package app.briks.mobile

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Bg = Color(0xFF0E0F14)
private val Card = Color(0xFF171923)
private val Accent = Color(0xFF8B5CF6)
private val Muted = Color(0xFF9AA0B4)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("briks", Context.MODE_PRIVATE)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Card)) {
                Surface(Modifier.fillMaxSize(), color = Bg) { Root(prefs) }
            }
        }
    }
}

@Composable
private fun Root(prefs: android.content.SharedPreferences) {
    var session by remember { mutableStateOf<Session?>(null) }
    var booting by remember { mutableStateOf(prefs.getString("refresh", null) != null) }
    LaunchedEffect(Unit) {
        val rt = prefs.getString("refresh", null) ?: return@LaunchedEffect
        session = withContext(Dispatchers.IO) { runCatching { Api.refresh(rt) }.getOrNull() }
        session?.let { prefs.edit().putString("refresh", it.refresh).apply() } ?: prefs.edit().remove("refresh").apply()
        booting = false
    }
    when {
        booting -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Accent) }
        session == null -> Login { s -> prefs.edit().putString("refresh", s.refresh).apply(); session = s }
        else -> Contacts(session!!) { prefs.edit().remove("refresh").apply(); session = null }
    }
}

@Composable
private fun Login(onDone: (Session) -> Unit) {
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(if (Api.configured) null else "Servidor de contas não configurado neste build.") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(28.dp).imePadding(), Arrangement.Center) {
        Text("Briks", style = MaterialTheme.typography.displaySmall, color = Accent)
        Text("Entre na sua conta", color = Muted, modifier = Modifier.padding(bottom = 24.dp))
        OutlinedTextField(email, { email = it }, label = { Text("E-mail") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(pass, { pass = it }, label = { Text("Senha") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        err?.let { Text(it, color = Color(0xFFF87171), modifier = Modifier.padding(top = 12.dp)) }
        Spacer(Modifier.height(20.dp))
        Button({
            busy = true; err = null
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { Api.signIn(email, pass) } }
                    .onSuccess(onDone).onFailure { err = it.message }
                busy = false
            }
        }, enabled = !busy && email.isNotBlank() && pass.isNotEmpty() && Api.configured, modifier = Modifier.fillMaxWidth().height(50.dp)) {
            Text(if (busy) "Entrando…" else "Entrar")
        }
    }
}

@Composable
private fun Contacts(s0: Session, onLogout: () -> Unit) {
    var s by remember { mutableStateOf(s0) }
    var friends by remember { mutableStateOf<List<Friend>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            runCatching { withContext(Dispatchers.IO) { Api.beat(s); Api.friends(s) } }
                .onSuccess { friends = it; err = null }
                .onFailure {
                    err = it.message
                    withContext(Dispatchers.IO) { runCatching { Api.refresh(s.refresh) }.getOrNull() }?.let { n -> s = n }
                }
            delay(30_000)
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(20.dp, 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column {
                Text("Contatos", style = MaterialTheme.typography.headlineSmall)
                Text(s.name, color = Muted)
            }
            TextButton(onLogout) { Text("Sair") }
        }
        err?.let { Text(it, color = Color(0xFFF87171), modifier = Modifier.padding(horizontal = 20.dp)) }
        val list = friends
        when {
            list == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Accent) }
            list.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Nenhum amigo ainda. Adicione amigos pelo app do computador.", color = Muted, modifier = Modifier.padding(32.dp)) }
            else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                items(list.sortedByDescending { it.online }, key = { it.userId }) { f -> FriendRow(f) }
            }
        }
    }
}

@Composable
private fun FriendRow(f: Friend) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Card, MaterialTheme.shapes.large).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(Accent.copy(alpha = 0.25f), CircleShape), Alignment.Center) {
            Text(f.name.take(1).uppercase(), color = Accent)
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(f.name, maxLines = 1)
            Text(if (f.status.isNotBlank()) f.status else "@${f.nick}", color = Muted, maxLines = 1, style = MaterialTheme.typography.bodySmall)
        }
        Box(Modifier.size(10.dp).background(if (f.online) Color(0xFF34D399) else Color(0xFF4B5063), CircleShape))
    }
}
