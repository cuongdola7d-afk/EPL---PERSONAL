#!/bin/sh
set -eu
umask 077

fail() { echo "$1" >&2; exit 1; }
[ "${SPRING_PROFILES_ACTIVE:-}" = "prod,render" ] || fail 'Use SPRING_PROFILES_ACTIVE=prod,render.'
[ -n "${PREMIERHUB_DB_USER:-}" ] && [ -n "${PREMIERHUB_DB_PASSWORD:-}" ] || fail 'Configure the database credentials (PREMIERHUB_DB_USER, PREMIERHUB_DB_PASSWORD).'
case "${PREMIERHUB_JDBC_URL:-}" in
    *\?*|*\#*|*@*) fail 'Use a MySQL JDBC URL without query parameters, fragments or embedded credentials. TLS and UTC are configured by the render profile.' ;;
    jdbc:mysql://*/*) ;;
    *) fail 'Configure PREMIERHUB_JDBC_URL=jdbc:mysql://DB_HOST:DB_PORT/DATABASE.' ;;
esac

# Optional custom CA bundle (e.g. Aiven private CA). If omitted and no default file exists,
# use the JDK system truststore (e.g. TiDB Cloud Starter / ISRG Root X1) with VERIFY_IDENTITY.
ca_file="${PREMIERHUB_DB_CA_FILE:-${PREMIERHUB_AIVEN_CA_FILE:-}}"
if [ -z "$ca_file" ] && [ -r /etc/secrets/aiven-ca.pem ]; then
    ca_file=/etc/secrets/aiven-ca.pem
fi

if [ -n "$ca_file" ]; then
    [ -r "$ca_file" ] || fail 'The configured database CA secret file is missing or unreadable.'
    tls_dir=$(mktemp -d /tmp/prismaxi-tls.XXXXXX)
    # Import every CA in the bundle, including old/new CAs during certificate rotation.
    awk -v dir="$tls_dir" '
        /-----BEGIN CERTIFICATE-----/ {
            if (inside) exit 1
            count++; inside=1; file=dir "/ca-" count ".pem"
        }
        inside { sub(/\r$/, ""); print > file }
        /-----END CERTIFICATE-----/ { close(file); inside=0 }
        END { if (inside || count == 0) exit 1 }
    ' "$ca_file" || fail 'The database CA bundle is not valid PEM.'
    for certificate in "$tls_dir"/ca-*.pem; do
        keytool -importcert -noprompt -alias "$(basename "$certificate" .pem)" \
            -file "$certificate" -keystore "$tls_dir/truststore.p12" \
            -storetype PKCS12 -storepass changeit >/dev/null 2>&1 \
            || fail 'Cannot import the database CA; refusing to start without certificate verification.'
    done
    # This truststore contains public CA certificates only; changeit is not a database credential.
    export PREMIERHUB_DB_TRUSTSTORE_URL="file:$tls_dir/truststore.p12"
    export PREMIERHUB_DB_TRUSTSTORE_TYPE="PKCS12"
else
    cacerts="${JAVA_HOME:-/opt/java/openjdk}/lib/security/cacerts"
    [ -r "$cacerts" ] || fail 'JDK system truststore (cacerts) is missing or unreadable; refusing to start without certificate verification.'
    export PREMIERHUB_DB_TRUSTSTORE_URL="file:$cacerts"
    export PREMIERHUB_DB_TRUSTSTORE_TYPE="JKS"
fi

exec java -jar /app/app.jar "$@"
