#!/usr/bin/env bash
set -Eeuo pipefail

# Corre tests de integración para Loern usando una built de Ladybug e2e_test
# y una extensión Loern ya compilada.
#
# Uso:
#   run_tests.sh <ladybug-test-build-dir> <loern-extension-path> [all|call_nodes|reachable_by]
#
# Ejemplo:
#   run_tests.sh /ruta/a/ladybug/test-build ./loern-build reachable_by

usage() {
    cat <<USAGE
Uso:
  $(basename "$0") <ladybug-test-build-dir> <loern-extension-path> [all|call_nodes|reachable_by]

Opciones:
  -v, --verbose           Muestra la salida completa del runner e2e
  -h, --help              Muestra este mensaje

Argumentos:
  ladybug-test-build-dir  Directorio build de Ladybug que contiene e2e_test.
                          Comunmente: <ladybug>/build/relwithdebinfo
  loern-extension-path    Extensión Loern existente.
  test                    Selección de test opcional (default: all).

El script no configura o compila ninguno de los dos proyectos. Solamente copia
los archivos .test y Cypher statements en Ladybug, entonces ejecuta e2e_test.

Entorno:
  LBUG_SOURCE             Sobreescribe el Ladybug checkout si no puede leerse
                          desde el directorio build CMakeCache.txt.
  VERBOSE=1               Equivalente a --verbose, -v.
USAGE
}

fail() {
    printf 'Error: %s\n' "$*" >&2
    exit 1
}

VERBOSE="${VERBOSE:-0}"
POSITIONAL=()

while [[ $# -gt 0 ]]; do
    case "$1" in
        -h|--help)    usage; exit 0 ;;
        -v|--verbose) VERBOSE=1; shift ;;
        --)           shift; POSITIONAL+=("$@"); break ;;
        -*)           fail "Opción desconocida: $1 (probá --help)" ;;
        *)            POSITIONAL+=("$1"); shift ;;
    esac
done

set -- ${POSITIONAL[@]+"${POSITIONAL[@]}"}

[[ $# -ge 2 && $# -le 3 ]] || {
    usage >&2
    exit 2
}

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
LBUG_TEST_BUILD_DIR="$(realpath -e -- "$1")" || fail "No existe el build de tests de Ladybug: $1"
EXTENSION="$(realpath -e -- "$2")" || fail "No existe el build de Loern: $2"
TEST_SELECTION="${3:-all}"

case "$TEST_SELECTION" in
    all)
        TEST_ARGUMENT="loern"
        ;;
    call_nodes)
        TEST_ARGUMENT="loern/call_nodes.test"
        ;;
    reachable_by)
        TEST_ARGUMENT="loern/reachable_by.test"
        ;;
    *)
        fail "Test desconocido: '$TEST_SELECTION'. Usá all, call_nodes o reachable_by."
        ;;
esac

RUNNER="$(find "$LBUG_TEST_BUILD_DIR" -name e2e_test -type f -perm -u+x | head -n 1)"
[[ -n "$RUNNER" ]] || fail "No encontré e2e_test en $BUILD"

# El checkout de Ladybug sale del CMakeCache (o de LBUG_SOURCE)
CACHE="$LBUG_TEST_BUILD_DIR/CMakeCache.txt"
if [[ -z "${LBUG_SOURCE:-}" && -f "$CACHE" ]]; then
    LBUG_SOURCE="$(grep -h '^CMAKE_HOME_DIRECTORY:INTERNAL=' "$CACHE" | cut -d= -f2)"
fi
[[ -d "$LBUG_SOURCE/test" ]] || fail "Definí LBUG_SOURCE=/ruta/a/ladybug"

printf '==> Checkout Ladybug: %s\n' "$LBUG_SOURCE"
printf '==> Runner:           %s\n' "$RUNNER"
printf '==> Extensión:        %s\n' "$EXTENSION"
printf '==> Tests:            %s\n\n' "$TEST_SELECTION"

LOERN_TEST_DEST="$LBUG_SOURCE/test/test_files/loern"
LOERN_STMTS_DEST="$LBUG_SOURCE/test/statements/loern"

rm -rf "$LOERN_TEST_DEST" "$LOERN_STMTS_DEST"
mkdir -p "$LOERN_TEST_DEST" "$LOERN_STMTS_DEST"

for f in "$ROOT"/tests/test_files/*.test; do
    sed "s|@LOERN_EXTENSION_PATH@|$EXTENSION|g" "$f" > "$LOERN_TEST_DEST/$(basename "$f")"
done
cp "$ROOT"/tests/statements/* "$LOERN_STMTS_DEST/"

cd "$LBUG_SOURCE"

if [[ "${VERBOSE:-0}" == "1" ]]; then
    exec "$RUNNER" "${TEST_ARGUMENT}"
fi

OUT="$(mktemp)"
trap 'rm -f "$OUT"' EXIT

if "$RUNNER" "${TEST_ARGUMENT}" >"$OUT" 2>&1; then
    grep -E '^\[( +OK |  PASSED|==========)' "$OUT"
else
    status=$?
    cat "$OUT"
    exit "$status"
fi

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd -- "${SCRIPT_DIR}/.." && pwd)"
TEST_SOURCE_DIR="${PROJECT_ROOT}/tests"