$filePath = "c:\Users\oscar\projects\LORIGINAL\projects\LFT\backend\src\main\java\com\loriginal\lft\config\JacksonConfig.java"
if (Test-Path $filePath) {
    Remove-Item -Path $filePath -Force
    Write-Output "DELETED successfully"
} else {
    Write-Output "FILE NOT FOUND - searching..."
    Get-ChildItem -Path "c:\Users\oscar\projects\LORIGINAL\projects\LFT\backend\src" -Recurse -Filter "JacksonConfig.java" | Select-Object FullName
}
