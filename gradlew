#!/bin/sh
# Windows / PowerShell 7 entry point; environment paths are read by the driver.
exec pwsh -NoProfile -File "$(dirname "$0")/tools/gradle.ps1" "$@"
