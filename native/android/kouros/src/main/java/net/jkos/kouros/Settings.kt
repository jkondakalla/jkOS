package net.jkos.kouros

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.jkos.app.alpha.AppWork
import net.jkos.app.alpha.Load
import net.jkos.app.alpha.attempt
import net.jkos.app.alpha.auth.Auth
import net.jkos.app.alpha.auth.AuthState
import net.jkos.app.alpha.kouros.KourosApi
import net.jkos.app.alpha.kouros.Signals

@Composable
fun SettingsPage() {
    val act = LocalActions.current
    val scope = rememberCoroutineScope()
    val auth by Auth.state.collectAsState()
    val user = (auth as? AuthState.SignedIn)?.user
    val (state, retry) = loaded("settings") { KourosApi.signalSettings() }
    val s = (state as? Load.Ready)?.value
    var sure by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = LocalFoot.current)) {
        IconKey(Glyphs.Back, "Back", Modifier.padding(start = 6.dp, top = 4.dp), onClick = act.back)
        Line("Settings", Type.hero, Modifier.padding(start = Edge, bottom = 18.dp))
        Block {
            Text(user?.name ?: "", style = Type.row)
            Text(user?.email ?: "", style = Type.sub)
            Word("Sign out", Modifier.padding(top = 4.dp)) { AppWork.scope.launch { Auth.signOut() } }
        }
        Block {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Learn from how I listen", Modifier.weight(1f), style = Type.row)
                Switch(s?.recording == true, enabled = s != null, onCheckedChange = { on ->
                    scope.launch {
                        val r = attempt { KourosApi.setRecording(on) }
                        if (r is Load.Ready) { Signals.allow(r.value.recording); retry() } else act.say("That didn't save. Try again.")
                    }
                })
            }
            Text(SIGNALS_WHAT.removeSuffix(" You can turn it off or delete it in Settings.") + (s?.let { " Details are deleted after ${it.keptMonths} months." } ?: ""), Modifier.padding(top = 6.dp), style = Type.sub)
            Word(if (sure) "Delete for good?" else "Delete what it has noted", color = if (sure) Ink.bad else LocalAccent.current) {
                if (!sure) sure = true else scope.launch {
                    val r = attempt { KourosApi.eraseSignals() }
                    act.say(if (r is Load.Ready) "Deleted ${r.value}. Your play history and playlists are untouched." else "That didn't work. Try again."); sure = false
                }
            }
        }
        Text(with(Auth.config) { "KourOS $versionName · $environment" }, Modifier.padding(horizontal = Edge, vertical = 14.dp), style = Type.mono.copy(color = Ink.faint))
    }
}

@Composable
private fun Block(content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = Edge).padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Ink.card).padding(16.dp)) { content() }
}
