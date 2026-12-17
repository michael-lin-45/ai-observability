#Requires -Version 7.0
[CmdletBinding()]
param(
  [switch]$StageOnly,
  [switch]$SkipJavaBuild,
  [string]$ObsJar,
  [string]$OutputRoot,
  [string]$OfflineBinsDirectory,
  [string]$CollectorVersion,
  [string]$PrometheusVersion,
  [ValidateSet('arm64','amd64')][string]$Architecture
)
$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot '../../../observability/deploy/build-obs-bundle.ps1') @PSBoundParameters
