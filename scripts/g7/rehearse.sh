#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
old=aa197880e98bc2384d8c30a119f3485e22822a5e
changes=src/main/resources/db/changelog/changes
container=$(docker run --rm -d --network none -e POSTGRES_HOST_AUTH_METHOD=trust postgres:17)
trap 'docker stop -t 1 "$container" >/dev/null' EXIT
inside() { docker exec -i "$container" "$@"; }
sql() { inside psql -XqAt -v ON_ERROR_STOP=1 -U postgres -d "$@"; }
for i in {1..60}; do
    if inside pg_isready -h localhost -U postgres >/dev/null; then break; fi
    sleep 1
done
inside createdb -U postgres rehearsal
{
    for f in $(git ls-tree -r --name-only "$old" "common/$changes" | grep '\.sql$'); do
        git show "$old:$f"
        echo
    done
    cat scripts/g7/fixture.sql
} | sql rehearsal
inside pg_dump -U postgres -Fc rehearsal -f /tmp/pre.dump
snapshot() {
    sql "$1" -c "select encode(sha256(convert_to(string_agg(to_jsonb(t)::text,'' order by id),'UTF8')),'hex') from $2 t"
}
tables=(account task task_trigger task_progress task_run task_wait recruitment_item meeting_record artifact gateway_call gateway_publication task_outbox)
inventory() {
    for table in "${tables[@]}"; do
        echo "$table $(snapshot "$1" "$table")"
    done
}
before=$(inventory rehearsal)
echo 'ALTER SCHEMA public RENAME TO legacy; CREATE SCHEMA public;' | sql rehearsal
cat "$changes"/*.sql | sql rehearsal
echo "INSERT INTO account(id,issuer,oidc_subject) VALUES(2,'issuer','a'),(1,'other','a');" | sql rehearsal
sql rehearsal < scripts/g7/import.sql
first=$(snapshot rehearsal task_archive_entry)
sql rehearsal < scripts/g7/import.sql >/dev/null
test "$first" = "$(snapshot rehearsal task_archive_entry)"
sql rehearsal < scripts/g7/check.sql
# 原键参数变化时必须拒绝覆盖，整个导入事务回滚。
echo "UPDATE legacy.gateway_call SET digest='changed' WHERE id=1;" | sql rehearsal
if conflict=$(sql rehearsal < scripts/g7/import.sql 2>&1); then
    echo "源摘要冲突未拦截" >&2
    exit 1
fi
grep -q "归档冲突" <<< "$conflict"
test "$first" = "$(snapshot rehearsal task_archive_entry)"
inside createdb -U postgres rollback
inside pg_restore -U postgres -e -d rollback /tmp/pre.dump
test "$before" = "$(inventory rollback)"
echo "restore=$before archive=$first"
