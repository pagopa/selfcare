#!/bin/sh
set -e

CONN="DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;AccountKey=Eby8vdM02xNOcqFlqUwJPLlmEtlCD9I1QhZT4gRjAAHEDPazjFIwtg==;BlobEndpoint=http://azurite:10000/devstoreaccount1;"

sleep 5

# Containers
az storage container create --name sc-d-documents-blob --connection-string "$CONN" >/dev/null
az storage container create --name sc-d-usrattach-blob --connection-string "$CONN" >/dev/null
az storage container create --name sc-d-pnpg-documents-blob --connection-string "$CONN" >/dev/null
az storage container create --name sc-d-pnpg-usrattach-blob --connection-string "$CONN" >/dev/null
az storage container create --name products --connection-string "$CONN" >/dev/null

# Contract templates (html/pdf) used by scenarios
az storage blob upload --container-name sc-d-documents-blob --file /workspace/contracts/contract-template.html --name "contract-templates/prod-test/5ca7f491-5770-40ba-baf0-6fe612bba14e.html" --overwrite true --connection-string "$CONN" >/dev/null
az storage blob upload --container-name sc-d-documents-blob --file /workspace/contracts/contract-template.pdf --name "contract-templates/prod-test/76f9cfd4-e9ae-4eeb-8ed3-1285cc5968d6.pdf" --overwrite true --connection-string "$CONN" >/dev/null

# Valid PDF fixture used by current_signed_contract.feature downloads.
for onboarding in curr-root-onb curr-update-completed-onb curr-failed-root-onb curr-activate-root-onb; do
  filename=signed_contratto_adesione.pdf
  if [ "$onboarding" = "curr-update-completed-onb" ]; then
    filename=signed_contratto_aggiornamento.pdf
  fi
  az storage blob upload --container-name sc-d-documents-blob --file /workspace/pdf/test.pdf \
	--name "parties/docs/$onboarding/$filename" --overwrite true --connection-string "$CONN" >/dev/null
done
az storage blob upload --container-name sc-d-documents-blob --file /workspace/pdf/test.pdf \
  --name "parties/docs/curr-failed-update-onb/signed_contratto_fallito.pdf" --overwrite true --connection-string "$CONN" >/dev/null

# Multitenant isolation fixtures: same onboarding id, different file per tenant container.
az storage blob upload --container-name sc-d-documents-blob --file /workspace/pdf/test.pdf \
  --name "parties/docs/shared-onb/signed_ar.pdf" --overwrite true --connection-string "$CONN" >/dev/null
az storage blob upload --container-name sc-d-pnpg-documents-blob --file /workspace/pdf/test.pdf \
  --name "parties/docs/shared-onb/signed_pnpg.pdf" --overwrite true --connection-string "$CONN" >/dev/null
az storage blob upload --container-name sc-d-pnpg-documents-blob --file /workspace/pdf/test.pdf \
  --name "parties/docs/pnpg-only-onb/signed_pnpg_only.pdf" --overwrite true --connection-string "$CONN" >/dev/null

# Product definition used by document-ms
az storage blob upload --container-name products --file /workspace/products/product.json --name products.json --overwrite true --connection-string "$CONN" >/dev/null

echo "BLOBSTORAGE INITIALIZED."
