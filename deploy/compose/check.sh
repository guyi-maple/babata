#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
minio_credentials=$(docker compose config --format json | python3 -c '
import json, sys
env = json.load(sys.stdin)["services"]["minio"]["environment"]
print(env["MINIO_ROOT_USER"] + ":" + env["MINIO_ROOT_PASSWORD"])
')
docker compose exec -T postgres psql -U root -d babata -c 'SELECT 1'
bucket="http://127.0.0.1:${S3_PORT:-9000}/babata-check-$(openssl rand -hex 8)"
s3() {
  curl -fsS --aws-sigv4 aws:amz:us-east-1:s3 --config - "$@" <<< "user = \"$minio_credentials\""
}
s3 -X PUT "$bucket"
trap 's3 -X DELETE "$bucket/check"; s3 -X DELETE "$bucket"' EXIT
s3 -X PUT --data-binary 'babata' "$bucket/check"
[[ "$(s3 "$bucket/check")" == babata ]]
echo 'S3 read/write OK'
issuer="http://127.0.0.1:${OIDC_PORT:-18080}/realms/babata"
curl -fsS --retry 30 --retry-delay 2 --retry-all-errors --max-time 5 "$issuer/.well-known/openid-configuration" |
  python3 -c 'import json,sys; assert json.load(sys.stdin)["issuer"] == sys.argv[1]' "$issuer"
echo 'OIDC discovery OK'
