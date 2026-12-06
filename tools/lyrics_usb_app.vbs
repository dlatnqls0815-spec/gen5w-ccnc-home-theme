' Lyrics USB app launcher: runs node without a console window.
' node.exe: bundled (node\node.exe next to this file) -> dev PC (%LOCALAPPDATA%\k8-tools\node) -> PATH
Set sh = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
dir = fso.GetParentFolderName(WScript.ScriptFullName)
node = dir & "\node\node.exe"
If Not fso.FileExists(node) Then node = sh.ExpandEnvironmentStrings("%LOCALAPPDATA%") & "\k8-tools\node\node.exe"
If Not fso.FileExists(node) Then node = "node.exe"
sh.CurrentDirectory = dir
sh.Run """" & node & """ """ & dir & "\lyrics_usb_app.cjs""", 0, False
