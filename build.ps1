# Windows PowerShell 5.1 or PowerShell 7, JDK 17 or 21 (also tested with 25).
param([string] $DependencyCache = (Join-Path $PSScriptRoot 'build\deps'))
$ErrorActionPreference = 'Stop'
function Invoke-Checked {
    param([string] $Program)
    & $Program @args
    if ($LASTEXITCODE -ne 0) { throw "$Program failed ($LASTEXITCODE)" }
}
function Get-Sources {
    param([string] $Folder)
    Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot $Folder) -Recurse -Filter '*.java' -File |
        Sort-Object -Property FullName | Select-Object -ExpandProperty FullName
}
$build = Join-Path $PSScriptRoot 'build'
$run = Join-Path $build ('run-' + [Guid]::NewGuid().ToString('N').Substring(0, 8))
$tools = Join-Path $PSScriptRoot 'tools'
$assets = Join-Path $PSScriptRoot 'src\main\resources'
$package = Join-Path $build 'gtterminal-0.6.10-mc1.7.10.jar'
$deps = (New-Item -ItemType Directory -Force -Path $DependencyCache).FullName
foreach ($dir in 'classes','tests','supply','tools') {
    New-Item -ItemType Directory -Force -Path (Join-Path $run $dir) | Out-Null
}
$files = Get-Content -LiteralPath (Join-Path $tools 'dependencies.json') -Encoding UTF8 -Raw | ConvertFrom-Json
foreach ($file in $files) {
    $path = Join-Path $deps $file.name
    if (!(Test-Path -LiteralPath $path)) {
        Write-Host "Fetching $($file.name)"
        $download = Join-Path $run ($file.name + '.download')
        Invoke-Checked curl.exe -fSL --show-error --silent --retry 3 --connect-timeout 30 --max-time 300 -o $download $file.url
        if ((Get-FileHash -LiteralPath $download -Algorithm SHA256).Hash -ne $file.sha256) {
            throw "Download failed verification for $($file.name)"
        }
        Copy-Item -LiteralPath $download -Destination $path
    }
    if ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $file.sha256) {
        throw "Check the cached file $path (SHA-256 mismatch)"
    }
}

Push-Location -LiteralPath $deps
try {
    $flags = @('--release', '8', '-encoding', 'UTF-8', '-Xlint:-options', '-proc:none')
    $helpers = @(Get-Sources 'tools')
    Invoke-Checked javac @flags -classpath special.jar -d "$run\tools" @helpers
    Invoke-Checked java -classpath "$run\tools" Mappings
    foreach ($kind in 'dev','joined') {
        foreach ($base in 'mc','binaries') {
            $output = "$base-$kind.jar"
            if (!(Test-Path -LiteralPath $output)) {
                Invoke-Checked java -jar special.jar -q -i "$base.jar" -o "$run\$output" -m "$kind.srg"
                Copy-Item -LiteralPath "$run\$output" -Destination $output
            }
        }
    }
    $cp = 'mc-dev.jar;binaries-dev.jar;sl-dev.jar;unimixins.jar;lwjgl.jar;netty.jar'
    # The standalone verifier uses vanilla MCP stable-12 names, while RFG supplies GTNH's
    # mappings. Adapt disposable source copies only. Production SRG names are identical.
    $aliases = [ordered]@{
        'getItemDamage()' = 'getMetadata()'
        'getWorldObj()' = 'getWorld()'
        'func_150808_b(' = 'getBlockLightOpacity('
        'func_150806_e(' = 'getBlockTileEntityInChunk('
        'hasCustomInventoryName()' = 'isCustomInventoryName()'
        'addCraftingToCrafters(' = 'onCraftGuiOpened('
        'mouseMovedOrUp(' = 'mouseReleased('
        'func_146283_a(tip,' = 'drawHoveringText(tip,'
        'MovingObjectPosition.MovingObjectType' = 'MovingObjectPosition$MovingObjectType'
    }
    function Get-StandaloneJavaSources([string] $Folder) {
        $encoding = [Text.UTF8Encoding]::new($false)
        foreach ($file in (Get-Sources $Folder)) {
            $text = [IO.File]::ReadAllText($file)
            foreach ($aliasName in $aliases.Keys) {
                $text = $text.Replace($aliasName, $aliases[$aliasName])
            }
            $copy = Join-Path $run ('standalone' + $file.Substring($PSScriptRoot.Length))
            [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($copy)) | Out-Null
            [IO.File]::WriteAllText($copy, $text, $encoding)
            $copy
        }
    }
    $sources = @(Get-StandaloneJavaSources 'src\main\java')
    Invoke-Checked javac @flags -classpath "$cp;special.jar" -d "$run\classes" @sources
    $testcp = "$run\classes;$cp;special.jar;log4j-api.jar"
    $tests = @(Get-StandaloneJavaSources 'src\test\java')
    Invoke-Checked javac @flags -classpath $testcp -d "$run\tests" @tests
    $log = '-Dlog4j2.loggerContextFactory=org.apache.logging.log4j.simple.SimpleLoggerContextFactory'
    Invoke-Checked java $log -ea -classpath "$run\tests;$testcp;$assets" io.github.gtterminal.TerminalTest

    $supply = @(Get-StandaloneJavaSources 'src\test\supply')
    Invoke-Checked javac @flags -classpath "$testcp;gtnhlib-dev.jar" -d "$run\supply" @supply
    Invoke-Checked java $log -ea -classpath "$run\supply;$testcp;gtnhlib-dev.jar" io.github.gtterminal.SupplyTest

    Invoke-Checked jar cf "$run\dev.jar" -C "$run\classes" . -C $assets .
    # Live inheritance remaps references whose declaring owner is a vanilla superclass.
    Invoke-Checked java -classpath "special.jar;$cp;$run\dev.jar" net.md_5.specialsource.SpecialSource -l -q -i "$run\dev.jar" -o "$run\release.jar" -m prod.srg
    Invoke-Checked java -classpath "$run\tools;special.jar" Verify "$run\release.jar" mc-joined.jar binaries-joined.jar sl.jar unimixins.jar lwjgl.jar netty.jar
    Copy-Item -LiteralPath "$run\release.jar" -Destination $package -Force
    Write-Host "Built $package"
    Get-FileHash -LiteralPath $package -Algorithm SHA256
}
finally {
    Pop-Location
}

