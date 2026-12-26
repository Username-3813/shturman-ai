#!/usr/bin/env bash
# Операции только с отдельным Compose-проектом shturman-ai-staging.
set -Eeuo pipefail
umask 077
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
root=$PWD
envfile="$root/.env.staging"
project=shturman-ai-staging
db=shturman_staging

die() { printf '%s\n' "$*" >&2; exit 1; }
need() { command -v "$1" >/dev/null || die "Не найдена команда: $1"; }
usage() {
    cat <<'HELP'
scripts/staging.sh init https://staging.example.invalid
scripts/staging.sh up
scripts/staging.sh status
scripts/staging.sh smoke
scripts/staging.sh account user|ops
scripts/staging.sh backup FINGERPRINT_GPG
scripts/staging.sh journal-backup FINGERPRINT_GPG
scripts/staging.sh restore-check backups/staging/ИМЯ.dump.gpg backups/staging/ЖУРНАЛ.csv.gpg
scripts/staging.sh stop
HELP
}
valid_url() {
    [[ "$1" =~ ^https://[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?\.[A-Za-z]{2,}$ ]] \
        && [[ "${1,,}" != https://shturman-ai.ru && "${1,,}" != https://www.shturman-ai.ru ]]
}
init() {
    [[ $# == 1 ]] || die "Укажи HTTPS-адрес отдельного Staging-поддомена"
    valid_url "$1" || die "Нужен отдельный HTTPS-поддомен без порта и пути"
    need openssl
    [[ ! -e "$envfile" && ! -L "$envfile" ]] || die "Файл .env.staging уже существует. Не перезаписываю."
    local admin app jwt
    admin=$(openssl rand -hex 32)
    app=$(openssl rand -hex 32)
    jwt=$(openssl rand -hex 48)
    (set -o noclobber; printf 'STAGING_PUBLIC_BASE_URL=%s\nSTAGING_DB_ADMIN_PASSWORD=%s\nSTAGING_DB_APP_PASSWORD=%s\nSTAGING_JWT_SECRET=%s\nSTAGING_TRUSTED_PROXY=\nSTAGING_OPS_ALLOWLIST=\n' "$1" "$admin" "$app" "$jwt" > "$envfile")
    chmod 600 "$envfile"
    printf 'Создан .env.staging, права 600. Секреты не выводятся.\n'
}
value() {
    local key=$1
    [[ "$(grep -c "^$key=" "$envfile" || true)" == 1 ]] || die "В .env.staging должен быть ровно один параметр $key"
    sed -n "s/^$key=//p" "$envfile"
}
validate() {
    [[ -f "$envfile" && ! -L "$envfile" ]] || die "Сначала выполни init"
    [[ "$(stat -c %a "$envfile")" == 600 ]] || die "Установи chmod 600 .env.staging"
    local origin admin app jwt proxy ops
    origin=$(value STAGING_PUBLIC_BASE_URL)
    admin=$(value STAGING_DB_ADMIN_PASSWORD)
    app=$(value STAGING_DB_APP_PASSWORD)
    jwt=$(value STAGING_JWT_SECRET)
    proxy=$(value STAGING_TRUSTED_PROXY)
    ops=$(value STAGING_OPS_ALLOWLIST)
    valid_url "$origin" || die "Некорректный адрес Staging"
    [[ "$admin" =~ ^[a-f0-9]{64}$ && "$app" =~ ^[a-f0-9]{64}$ && "$jwt" =~ ^[a-f0-9]{96}$ && "$admin" != "$app" ]] || die "Некорректные или совпадающие секреты Staging. Используй init для нового контура."
    [[ -z "$proxy" || "$proxy" =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}/32$ ]] || die "STAGING_TRUSTED_PROXY: один проверенный IPv4/32 шлюза"
    if [[ -n "$ops" ]]; then
        local entry
        local -a entries
        IFS=, read -ra entries <<< "$ops"
        for entry in "${entries[@]}"; do
            [[ "$entry" =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}/32$ || "$entry" =~ ^[0-9a-fA-F:]+/128$ ]] || die "STAGING_OPS_ALLOWLIST: только точные адреса /32 или /128"
        done
    fi
    # Переменные оболочки не должны случайно переопределять отдельный dotenv.
    unset STAGING_PUBLIC_BASE_URL STAGING_DB_ADMIN_PASSWORD STAGING_DB_APP_PASSWORD STAGING_JWT_SECRET STAGING_TRUSTED_PROXY STAGING_OPS_ALLOWLIST
    need docker
    dc config --quiet
}
dc() { docker compose --project-name "$project" --project-directory "$root" --env-file "$envfile" -f "$root/compose.staging.yaml" "$@"; }
sql() { dc exec -T postgres psql --no-psqlrc -v ON_ERROR_STOP=1 -Atq -U postgres -d "$db" "$@"; }

smoke() {
    need curl
    need python3
    local url=http://127.0.0.1:18081 status cid
    curl -fsS --max-time 10 "$url/api/live" | python3 -c 'import json,sys; assert json.load(sys.stdin)["status"]=="ok"'
    curl -fsS --max-time 10 "$url/api/ping" | python3 -c 'import json,sys; assert json.load(sys.stdin)["database"]=="up"'
    curl -fsS --max-time 10 "$url/api/v1/config" | python3 -c 'import json,sys; assert not json.load(sys.stdin)["mapApiKey"]'
    curl -fsS --max-time 10 "$url/api/v1/demo/templates" | python3 -c 'import json,sys; v=json.load(sys.stdin); assert v["enabled"] and len(v["templates"])==5'
    status=$(curl -sS --max-time 10 -o /dev/null -w '%{http_code}' "$url/api/v1/ops/overview")
    [[ "$status" == 401 || "$status" == 403 ]] || die "OPS доступен без авторизации: $status"
    status=$(curl -sS --max-time 10 -o /dev/null -w '%{http_code}' "$url/actuator/health")
    [[ "$status" == 401 || "$status" == 403 || "$status" == 404 ]] || die "Actuator доступен: $status"
    cid=$(dc ps -q postgres)
    [[ -n "$cid" ]] || die "PostgreSQL не запущен"
    docker inspect --format '{{json .HostConfig.PortBindings}}' "$cid" | python3 -c 'import json,sys; assert all(not ports for ports in (json.load(sys.stdin) or {}).values()), "Порт БД опубликован"'
    [[ "$(sql -c "SELECT NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls) FROM pg_roles WHERE rolname='shturman_staging'")" == t ]] || die "Некорректные права пользователя БД"
    [[ "$(sql -c "SELECT count(*) FROM flyway_schema_history WHERE NOT success")" == 0 ]] || die "Есть неуспешная миграция Flyway"
    printf 'Staging: HTTP, БД, демо, закрытые OPS/Actuator, ключ карты, права БД и Flyway проверены.\n'
}

account() {
    [[ $# == 1 && ( "$1" == user || "$1" == ops ) ]] || die "Укажи account user или account ops"
    need htpasswd
    local LC_ALL=C
    local role=USER email=staging-user@example.invalid secret="" pass confirmation hash id
    if [[ "$1" == ops ]]; then
        need openssl; need base32
        role=OPS; email=staging-ops@example.invalid
        secret=$(openssl rand 20 | base32 | tr -d '=\n')
        [[ "$secret" =~ ^[A-Z2-7]{32}$ ]] || die "Не удалось создать секрет TOTP"
    fi
    [[ -t 0 ]] || die "Создание аккаунта требует интерактивного терминала"
    read -r -s -p "Пароль нового тестового аккаунта (12–72 ASCII символа): " pass; printf '\n'
    read -r -s -p "Повтори пароль: " confirmation; printf '\n'
    [[ "$pass" == "$confirmation" && "$pass" =~ ^[[:graph:]]{12,72}$ && $(LC_ALL=C printf '%s' "$pass" | wc -c) -le 72 ]] || die "Пароли не совпадают или имеют неподходящую длину"
    hash=$(printf '%s\n' "$pass" | htpasswd -niBC 12 staging); hash=${hash#*:}
    unset pass confirmation
    [[ "$hash" =~ ^\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53}$ ]] || die "Не удалось получить bcrypt"
    # Фиксированные адреса, проверенный bcrypt и BASE32: никаких произвольных SQL-значений.
    # Пароль и TOTP не передаются аргументами процессов. psql получает запрос по stdin.
    id=$(printf "INSERT INTO users (email,password_hash,full_name,role,ops_totp_secret,created_at,updated_at,email_verified_at) VALUES ('%s','%s','Staging test','%s',NULLIF('%s',''),now() AT TIME ZONE 'UTC',now() AT TIME ZONE 'UTC',now() AT TIME ZONE 'UTC') ON CONFLICT(email) DO NOTHING RETURNING id;\n" "$email" "$hash" "$role" "$secret" | sql)
    [[ "$id" =~ ^[0-9]+$ ]] || die "Аккаунт уже существует. Пароль и роль не изменены."
    printf 'Создан синтетический аккаунт: %s (%s).\n' "$email" "$role"
    if [[ "$role" == OPS ]]; then printf 'Секрет TOTP для приложения-аутентификатора (показывается один раз): %s\n' "$secret"; fi
    unset hash secret
}

backup() {
    [[ $# == 1 && "$1" =~ ^([0-9A-Fa-f]{40}|[0-9A-Fa-f]{64})$ ]] || die "Укажи проверенный отпечаток ключа GPG"
    need gpg; need sha256sum
    local recipient=$1 dir="$root/backups/staging" temp final cleanup_command
    gpg --batch --list-keys "$recipient" >/dev/null 2>&1 || die "Публичный ключ GPG не найден"
    mkdir -p -- "$dir"; chmod 700 "$dir"
    temp=$(mktemp "$dir/.backup.XXXXXXXX")
    printf -v cleanup_command 'rm -f -- %q' "$temp"
    trap "$cleanup_command" EXIT
    # Дамп нигде не сохраняется открытым. Резервный файл защищён ключом владельца.
    dc exec -T postgres pg_dump -U postgres -d "$db" --format=custom --no-owner --no-acl \
        | gpg --batch --yes --trust-model always --recipient "$recipient" --encrypt --output "$temp"
    [[ -s "$temp" ]] || die "Пустая резервная копия"
    final="$dir/staging-$(date -u +%Y%m%dT%H%M%SZ)-${temp##*.}.dump.gpg"
    mv -- "$temp" "$final"; trap - EXIT
    sha256sum -- "$final"
    printf 'Зашифрованная копия создана. Скопируй её за пределы сервера.\n'
}

journal_backup() {
    [[ $# == 1 && "$1" =~ ^([0-9A-Fa-f]{40}|[0-9A-Fa-f]{64})$ ]] || die "Укажи проверенный отпечаток ключа GPG"
    need gpg; need sha256sum
    local recipient=$1 dir="$root/backups/staging" temp final cleanup_command
    gpg --batch --list-keys "$recipient" >/dev/null 2>&1 || die "Публичный ключ GPG не найден"
    mkdir -p -- "$dir"; chmod 700 "$dir"
    temp=$(mktemp "$dir/.journal.XXXXXXXX")
    printf -v cleanup_command 'rm -f -- %q' "$temp"
    trap "$cleanup_command" EXIT
    sql -c "COPY (SELECT account_identity,account_id,event_id,deleted_at FROM account_deletion_journal ORDER BY deleted_at,event_id) TO STDOUT WITH CSV HEADER" \
        | gpg --batch --yes --trust-model always --recipient "$recipient" --encrypt --output "$temp"
    [[ -s "$temp" ]] || die "Пустой файл журнала"
    final="$dir/erasure-$(date -u +%Y%m%dT%H%M%SZ)-${temp##*.}.csv.gpg"
    mv -- "$temp" "$final"; trap - EXIT
    sha256sum -- "$final"
    printf 'Журнал зашифрован. Сохрани файл и контрольную сумму отдельно от резервной копии.\n'
}

restore_check() {
    [[ $# == 2 && -f "$1" && "$1" == *.dump.gpg && -f "$2" && "$2" == *.csv.gpg ]] || die "Укажи .dump.gpg и актуальный проверенный журнал .csv.gpg"
    need gpg; need openssl; need python3
    local file=$1 name="shturman-staging-restore-$(openssl rand -hex 8)" i ready=false expected actual cleanup_command
    # Новый контейнер без сетей, опубликованных портов и постоянных томов.
    POSTGRES_PASSWORD=$(openssl rand -hex 32) docker run -d --rm --name "$name" --network none \
        --memory 768m --cpus .75 --shm-size 128m --tmpfs /var/lib/postgresql/data:rw,size=768m \
        -e POSTGRES_PASSWORD -e POSTGRES_DB=shturman_restore postgres:17-alpine >/dev/null
    printf -v cleanup_command 'docker rm -f %q >/dev/null 2>&1 || true' "$name"
    trap "$cleanup_command" EXIT
    for i in {1..60}; do
        if docker exec "$name" pg_isready -h 127.0.0.1 -U postgres -d shturman_restore >/dev/null 2>&1; then ready=true; break; fi
        sleep 2
    done
    [[ "$ready" == true ]] || die "Изолированный PostgreSQL не готов"
    gpg --no-tty --decrypt -- "$file" | docker exec -i "$name" pg_restore -U postgres -d shturman_restore --exit-on-error --no-owner --no-acl
    expected=$(find src/main/resources/db/migration -maxdepth 1 -name 'V*__*.sql' | wc -l)
    actual=$(docker exec "$name" psql --no-psqlrc -v ON_ERROR_STOP=1 -Atq -U postgres -d shturman_restore -c "SELECT count(*) FROM flyway_schema_history WHERE success AND version IS NOT NULL")
    [[ "$actual" -eq "$expected" ]] || die "Число миграций копии ($actual) не совпадает с текущим кодом ($expected)"
    [[ "$(docker exec "$name" psql --no-psqlrc -v ON_ERROR_STOP=1 -Atq -U postgres -d shturman_restore -c 'SELECT count(*) FROM flyway_schema_history WHERE NOT success')" == 0 ]] || die "В копии есть неуспешная миграция"
    python3 scripts/account-erasure-replay.py "$2" \
        | docker exec -i "$name" psql --no-psqlrc -v ON_ERROR_STOP=1 -q -U postgres -d shturman_restore >/dev/null
    docker exec "$name" psql --no-psqlrc -v ON_ERROR_STOP=1 -U postgres -d shturman_restore -c 'SELECT (SELECT count(*) FROM users) AS accounts, (SELECT count(*) FROM trips) AS trips, (SELECT count(*) FROM provider_usage) AS provider_entries'
    printf 'Проверка восстановления завершена. Рабочая БД не изменялась.\n'
    docker rm -f "$name" >/dev/null
    trap - EXIT
}

action=${1:-help}; [[ $# -eq 0 ]] || shift
case "$action" in
    init) init "$@" ;;
    help|-h|--help) usage ;;
    up|status|smoke|account|backup|journal-backup|restore-check|stop)
        validate
        case "$action" in
            up) dc up --build -d --wait --wait-timeout 240 ;;
            status) dc ps ;;
            smoke) smoke ;;
            account) account "$@" ;;
            backup) backup "$@" ;;
            journal-backup) journal_backup "$@" ;;
            restore-check) restore_check "$@" ;;
            stop) dc stop ;;
        esac ;;
    *) usage; exit 1 ;;
esac
