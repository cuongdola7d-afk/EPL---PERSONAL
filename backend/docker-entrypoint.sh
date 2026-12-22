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

# TiDB Cloud Starter uses a public CA (ISRG Root X1): verify it with the JDK system truststore
# and VERIFY_IDENTITY from the render profile. No custom CA file is needed.
cacerts="${JAVA_HOME:-/opt/java/openjdk}/lib/security/cacerts"
[ -r "$cacerts" ] || fail 'JDK system truststore (cacerts) is missing or unreadable; refusing to start without certificate verification.'
export PREMIERHUB_DB_TRUSTSTORE_URL="file:$cacerts"
export PREMIERHUB_DB_TRUSTSTORE_TYPE="JKS"

exec java -jar /app/app.jar "$@"
