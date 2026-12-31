#!/usr/bin/env bash
set -e

SOURCE="${BASH_SOURCE[0]}"
while [ -h "$SOURCE" ]; do # resolve $SOURCE until the file is no longer a symlink
  DIR="$( cd -P "$( dirname "$SOURCE" )" && pwd )"
  SOURCE="$(readlink "$SOURCE")"
  [[ $SOURCE != /* ]] && SOURCE="$DIR/$SOURCE" # if $SOURCE was a relative symlink, we need to resolve it relative to the path where the symlink file was located
done
THIS_DIR="$( cd -P "$( dirname "$SOURCE" )" && pwd )"
source "$THIS_DIR/common.sh"

: "${KBADM_API_USERNAME:?Set KBADM_API_USERNAME to a configured chat user}"
# HTTP Basic sends the raw password; configure the property with {noop}... locally
# or {bcrypt}... in deployment, not this raw environment value.
: "${KBADM_API_PASSWORD:?Set KBADM_API_PASSWORD to the raw password for that user}"

# Override the complete URL when the application is behind a context path.
URL="${KBADM_APP_API_URL:-http://${KBADM_APP_API_HOST}:${KBADM_APP_API_PORT}/api/chat/stream}"

curl --silent --show-error --fail --no-buffer \
  --user "${KBADM_API_USERNAME}:${KBADM_API_PASSWORD}" \
  --header 'Content-Type: application/json' \
  --data '{"kb":"kbzero","prompt":"test prompt"}' \
  "$URL"
