r=$1; tag=$2; out=$3
T=$(curl -s "https://auth.docker.io/token?service=registry.docker.io&scope=repository:$r:pull" | python3 -c "import json,sys; print(json.load(sys.stdin)['token'])")
H="Authorization: Bearer $T"; A="Accept: application/vnd.oci.image.manifest.v1+json, application/vnd.oci.image.index.v1+json, application/vnd.docker.distribution.manifest.v2+json"
curl -s -H "$H" -H "$A" https://registry-1.docker.io/v2/$r/manifests/$tag > man-$out.json
python3 -c "
import json,sys
m=json.load(open('man-$out.json')); print(json.dumps(m)[:1500])
ls=[l for l in m['layers'] if 'mmproj' not in str(l)]
l=max(ls,key=lambda l:l['size']); open('dig-$out','w').write(l['digest'])"
[ "$4" = dl ] && curl -sSL --retry 3 -H "$H" https://registry-1.docker.io/v2/$r/blobs/$(cat dig-$out) -o models/$out.gguf && ls -l models/$out.gguf
