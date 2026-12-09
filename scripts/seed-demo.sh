#!/usr/bin/env bash
# Creates demo users, accounts and transfers through the public API.
# Usage: ./scripts/seed-demo.sh [base-url]   (default: http://localhost:4200, the docker compose front)
#
# Demo logins (fictitious data):
#   lucas@example.com  / lucas-password
#   camila@example.com / camila-password
set -euo pipefail

BASE="${1:-http://localhost:4200}"

uuid() { uuidgen 2>/dev/null | tr 'A-Z' 'a-z' || cat /proc/sys/kernel/random/uuid; }
json_field() { sed -E "s/.*\"$1\":\"?([^\",}]*)\"?.*/\1/"; }

post() { # path body [token]
  curl -sS -f -X POST "$BASE$1" -H 'Content-Type: application/json' \
    ${3:+-H "Authorization: Bearer $3"} ${4:+-H "Idempotency-Key: $4"} -d "$2"
}

login_or_register() { # email password -> token
  post /api/auth/register "{\"email\":\"$1\",\"password\":\"$2\"}" >/dev/null 2>&1 || true
  post /api/auth/login "{\"email\":\"$1\",\"password\":\"$2\"}" | json_field accessToken
}

open_account() { post /api/accounts "{\"currency\":\"$2\"}" "$1" | json_field id; }

deposit() { # token account amount currency
  post "/api/accounts/$2/deposits" "{\"amount\":$3,\"currency\":\"$4\"}" "$1" "$(uuid)" >/dev/null
}

transfer() { # token from to amount description
  post /api/transfers "{\"sourceAccountId\":\"$2\",\"destinationAccountId\":\"$3\",\"amount\":$4,\"currency\":\"BRL\",\"description\":\"$5\"}" \
    "$1" "$(uuid)" >/dev/null
}

echo "Seeding demo data at $BASE"
LUCAS=$(login_or_register lucas@example.com lucas-password)
CAMILA=$(login_or_register camila@example.com camila-password)

if curl -sS -f "$BASE/api/accounts" -H "Authorization: Bearer $LUCAS" | grep -q '"id"'; then
  echo "Demo data already present, nothing to do."
  exit 0
fi

LUCAS_BRL=$(open_account "$LUCAS" BRL)
LUCAS_USD=$(open_account "$LUCAS" USD)
CAMILA_BRL=$(open_account "$CAMILA" BRL)

deposit "$LUCAS" "$LUCAS_BRL" 2500.00 BRL
deposit "$LUCAS" "$LUCAS_USD" 300.00 USD
deposit "$CAMILA" "$CAMILA_BRL" 800.00 BRL

transfer "$LUCAS" "$LUCAS_BRL" "$CAMILA_BRL" 150.00 "Aluguel da quadra"
transfer "$CAMILA" "$CAMILA_BRL" "$LUCAS_BRL" 42.90 "Pizza de sexta"
transfer "$LUCAS" "$LUCAS_BRL" "$CAMILA_BRL" 89.90 "Presente de aniversário"
transfer "$LUCAS" "$LUCAS_BRL" "$LUCAS_USD" 500.00 "Reserva em dólar"  # BRL -> USD pela cotação do dia

echo "Done."
echo "  lucas@example.com  / lucas-password   (BRL $LUCAS_BRL, USD $LUCAS_USD)"
echo "  camila@example.com / camila-password  (BRL $CAMILA_BRL)"
