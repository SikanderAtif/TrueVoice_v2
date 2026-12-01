import Foundation

let path = "app/src/main/java/com/truevoice/app/ui/Screens.kt"
var lines = try! String(contentsOfFile: path).components(separatedBy: .newlines)

// Find where CallScreen function actually ends.
// Right now, because I messed up earlier, there are missing closing brackets.
// Let's just rewrite the end of CallScreen to fix the missing brackets.
