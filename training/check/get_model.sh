#!/usr/bin/env bash
# Downloads Gemma 4 as a .gguf file for this computer, from Docker's own model library, and checks it arrived whole.
#   bash get_model.sh e2b        (about 3 GB; or e4b, about 5 GB)
set -euo pipefail
tag="${1:?e2b or e4b}-qat"; out="${2:-$1.gguf}"; repo=ai/gemma4
token=$(curl -fsS "https://auth.docker.io/token?service=registry.docker.io&scope=repository:$repo:pull" | python3 -c "import json,sys; print(json.load(sys.stdin)['token'])")
get() { curl -fsSL --retry 3 -H "Authorization: Bearer $token" "$@"; }
digest=$(get -H "Accept: application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json" "https://registry-1.docker.io/v2/$repo/manifests/$tag" |
  python3 -c "import json,sys; print(max((l for l in json.load(sys.stdin)['layers'] if 'mmproj' not in str(l)), key=lambda l: l['size'])['digest'])")
get "https://registry-1.docker.io/v2/$repo/blobs/$digest" -o "$out"
echo "${digest#sha256:}  $out" | sha256sum -c -
