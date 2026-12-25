#!/usr/bin/env bash
# Creates the release signing key once and stores it as GitHub Actions secrets.
# Keep the folder it prints: without this key, installed copies can never be updated again.
set -euo pipefail

repo="${1:-riyadmondol2006/BattNavo}"
dir="${BATTNAVO_SIGNING_DIR:-$HOME/.battnavo-signing}"
store="$dir/release.jks"
env_file="$dir/signing.env"

command -v keytool > /dev/null || { echo "keytool is missing. Install a JDK first." >&2; exit 1; }
command -v gh > /dev/null || { echo "gh is missing. See https://cli.github.com" >&2; exit 1; }
gh auth status > /dev/null

umask 077
mkdir -p "$dir"
if [ -f "$store" ] && [ -f "$env_file" ]; then
  echo "Using the existing key in $dir"
elif [ -e "$store" ] || [ -e "$env_file" ]; then
  echo "$dir holds only half of a key. Restore the missing file or move the folder away." >&2
  exit 1
elif gh secret list --repo "$repo" | grep -q '^KEYSTORE_BASE64'; then
  echo "$repo already has a signing key, but $dir is missing here." >&2
  echo "A new key would lock every installed copy out of updates. Restore your backup of that folder instead." >&2
  exit 1
else
  password="$(head -c 32 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | cut -c1-32)"
  KS_PASS="$password" keytool -genkeypair -keystore "$store" -storetype PKCS12 -alias battnavo \
    -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=BattNavo" -storepass:env KS_PASS -keypass:env KS_PASS
  printf 'KEYSTORE_PASSWORD=%s\nKEY_ALIAS=battnavo\nKEY_PASSWORD=%s\n' "$password" "$password" > "$env_file"
  echo "Created a new key in $dir"
fi

# shellcheck disable=SC1090
. "$env_file"
base64 < "$store" | tr -d '\n' | gh secret set KEYSTORE_BASE64 --repo "$repo"
printf '%s' "$KEYSTORE_PASSWORD" | gh secret set KEYSTORE_PASSWORD --repo "$repo"
printf '%s' "$KEY_ALIAS" | gh secret set KEY_ALIAS --repo "$repo"
printf '%s' "$KEY_PASSWORD" | gh secret set KEY_PASSWORD --repo "$repo"

echo
echo "Secrets are set for $repo. Back up $dir somewhere safe."
echo "Publish the first release with: gh workflow run release.yml --repo $repo"
