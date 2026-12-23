$ErrorActionPreference = 'Stop'
$maven = Join-Path $PSScriptRoot '.tools\apache-maven-3.10.2\bin\mvn.cmd'
if (-not (Test-Path -LiteralPath $maven)) {
    throw 'No se encontró Maven portable en .tools. Consulta la sección Ejecutar de README.md.'
}
& $maven javafx:run @args
exit $LASTEXITCODE
