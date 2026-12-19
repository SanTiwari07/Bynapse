# Run from Windows PowerShell 5.1. The source case and all its assertions stay unchanged.
param(
    [ValidateSet("David", "Zira")][string]$Voice = "David",
    [switch]$WakeCommands,
    [switch]$TripSpeech,
    [switch]$ItemSpeech
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Speech
$root = Split-Path -Parent $PSScriptRoot
$source = Join-Path $root "evals/rehearsal.jsonl"
$target = Join-Path $root "build/speech-fixture"
if ((@(@($TripSpeech, $WakeCommands, $ItemSpeech) | Where-Object { $_ })).Count -gt 1) { throw "Choose only one speech suite." }
if ($ItemSpeech) {
    $source = Join-Path $root "evals/item-speech.jsonl"
    $target = Join-Path $root "build/item-speech"
} elseif ($TripSpeech) {
    $source = Join-Path $root "evals/trip-speech.jsonl"
    $target = Join-Path $root "build/trip-speech"
} elseif ($WakeCommands) {
    $source = Join-Path $root "evals/wake-commands.jsonl"
    $target = Join-Path $root "build/wake-commands"
}
$case = Get-Content -LiteralPath $source -Encoding UTF8 -Raw | ConvertFrom-Json
if ($case.lang -ne "en" -or $case.turns.Count -lt 1 -or $case.steps.Count -ne $case.turns.Count -or
    (!$WakeCommands -and !$TripSpeech -and !$ItemSpeech -and $case.turns.Count -ne 15) -or
    $case.offline -ne $true -or $case.onlineTurns -contains $true -or
    $case.check.cloud -or $case.steps.cloud -contains $true) {
    throw "Expected one English rehearsal with offline-only checks."
}
$case | Add-Member -NotePropertyName speechFixture -NotePropertyValue $true -Force
[IO.Directory]::CreateDirectory($target) | Out-Null

# Spell out the acronym and speak the PIN one digit at a time. Keep dates and sums intact.
function ConvertTo-RehearsalSpeech([string]$Text) {
    $digits = "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine"
    $spoken = $Text -replace '\bATM\b', 'A T M' -replace '\bPIN\b', 'pin'
    return [regex]::Replace($spoken, '\bpin\s+(?:is\s+)?(\d+)\b', {
        param($match)
        $number = $match.Groups[1].Value
        $words = ($number.ToCharArray() | ForEach-Object { $digits[[int]::Parse($_)] }) -join " "
        $match.Value.Replace($number, $words)
    })
}

$format = [System.Speech.AudioFormat.SpeechAudioFormatInfo]::new(
    16000, [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen,
    [System.Speech.AudioFormat.AudioChannel]::Mono)
$lead = [byte[]]::new([int]($format.AverageBytesPerSecond * 0.6))
$tail = [byte[]]::new([int]($format.AverageBytesPerSecond * 2.1))
$synth = [System.Speech.Synthesis.SpeechSynthesizer]::new()
try {
    $synth.SelectVoice("Microsoft $Voice Desktop")
    $synth.Rate = -1
    for ($i = 0; $i -lt $case.turns.Count; $i++) {
        $name = "rehearsal-{0:D2}.pcm" -f ($i + 1)
        $audio = [IO.MemoryStream]::new()
        try {
            $synth.SetOutputToAudioStream($audio, $format)
            $synth.Speak((ConvertTo-RehearsalSpeech $case.turns[$i]))
            $synth.SetOutputToNull()
            $pcm = $audio.ToArray()
            if ($pcm.Length -lt 3200 -or $pcm.Length % 2 -ne 0 -or
                [Text.Encoding]::ASCII.GetString($pcm, 0, 4) -eq "RIFF" -or
                [BitConverter]::ToString($pcm) -notmatch '[1-9A-F]') {
                throw "Invalid raw audio for $name"
            }
            $path = Join-Path $target $name
            $output = [IO.File]::Create($path)
            try {
                $output.Write($lead, 0, $lead.Length)
                $output.Write($pcm, 0, $pcm.Length)
                $output.Write($tail, 0, $tail.Length)
            } finally { $output.Dispose() }
        } finally { $audio.Dispose() }
    }
} finally { $synth.Dispose() }

$json = $case | ConvertTo-Json -Depth 12 -Compress
[IO.File]::WriteAllLines((Join-Path $target "rehearsal.jsonl"), [string[]]@($json), [Text.UTF8Encoding]::new($false))
Write-Output "Wrote $($case.turns.Count) offline $Voice clips and rehearsal.jsonl in $target"
