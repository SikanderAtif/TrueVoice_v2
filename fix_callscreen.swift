import Foundation

let path = "app/src/main/java/com/truevoice/app/ui/Screens.kt"
var lines = try! String(contentsOfFile: path).components(separatedBy: .newlines)

let searchString = "is CallState.Ended -> { Header(state.reason, \"\"); Spacer(Modifier.height(1.dp)) }"
if let idx = lines.firstIndex(where: { $0.contains(searchString) }) {
    // We insert the missing conditions before this line
    let missingCode = """
            is CallState.Outgoing -> { Header("Calling…", peerName); HangUp(cm) }
            is CallState.Connecting -> { Header("Connecting…", peerName); HangUp(cm) }
            is CallState.Active -> {
                var secs by remember { mutableLongStateOf(0L) }
                LaunchedEffect(state.startedAt) {
                    while (true) { secs = (SystemClock.elapsedRealtime() - state.startedAt) / 1000; delay(500) }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Header("%02d:%02d".format(secs / 60, secs % 60), peerName)
                    VerdictBanner(verdict)
                    if (peerAnalysing) Text("$peerName's app is also analysing this call for AI-generated voices (live, not stored).", fontSize = 13.sp)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FilterChip(selected = muted, onClick = { cm.setMuted(!muted) }, label = { Text(if (muted) "Muted" else "Mute") })
                        FilterChip(selected = speaker, onClick = { cm.setSpeaker(!speaker) }, label = { Text("Speaker") })
                    }
                    HangUp(cm)
                }
            }
"""
    lines.insert(missingCode, at: idx)
    try! lines.joined(separator: "\n").write(toFile: path, atomically: true, encoding: .utf8)
}
