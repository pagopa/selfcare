###############################################################################
# GLOBAL VARIABLES
###############################################################################
module "local" {
  source = "../../_modules/local-env"

  env                   = "prod"
  env_short             = "p"
  domain                = "ar"
  nat_rg_name           = "selc-p-nat-rg"
  nat_gw_name           = "selc-p-nat_gw"
  nat_pip_outbound_name = "selc-p-aksoutbound-pip-01"

  dns_zone_prefix                = "selfcare"
  api_dns_zone_prefix            = "api.selfcare"
  private_dns_name_domain        = "lemonpond-bb0b750e.westeurope.azurecontainerapps.io"
  container_app_environment_name = "selc-p-cae-002"
  ca_resource_group_name         = "selc-p-container-app-002-rg"
  container_app_max_replicas     = 5
  container_app_desired_replicas = "3"
  container_app_cpu              = 1.25
  container_app_memory           = "2.5Gi"
}

###############################################################################
# ONBOARDING FUNCTIONS
###############################################################################

locals {
  onboarding_functions = {
    name                      = "selc-${module.local.config.env_short}-onboarding-fn"
    subnet_cidr               = ["10.1.144.0/24"]
    always_on                 = true
    service_plan_sku          = "P1v3"
    service_plan_worker_count = 1
    nat_resource_group_name   = module.local.config.nat_rg_name
    nat_gateway_name          = module.local.config.nat_gw_name
    app_settings = {
      "SERVICE_TOKEN_ENFORCE"                           = "false"
      "APPLICATIONINSIGHTS_CONNECTION_STRING"           = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/appinsights-connection-string/)"
      "APPLICATIONINSIGHTS_ENABLE_AGENT"                = "true"
      "JAVA_OPTS"                                       = "-XX:-UseBASE64Intrinsics"
      "USER_REGISTRY_URL"                               = "https://api.pdv.pagopa.it/user-registry/v1"
      "MONGODB_CONNECTION_URI"                          = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/mongodb-connection-string/)"
      "MONGODB_CONNECTION_STRING_AR"                    = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/mongodb-connection-string/)"
      "MONGODB_CONNECTION_STRING_PNPG"                  = "@Microsoft.KeyVault(SecretUri=https://selc-p-pnpg-kv.vault.azure.net/secrets/mongodb-connection-string/)"
      "USER_REGISTRY_API_KEY"                           = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/user-registry-api-key/)"
      "USER_REGISTRY_API_KEY_AR"                        = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/user-registry-api-key/)"
      "USER_REGISTRY_API_KEY_PNPG"                      = "@Microsoft.KeyVault(SecretUri=https://selc-p-pnpg-kv.vault.azure.net/secrets/user-registry-api-key/)"
      "BLOB_STORAGE_ACCOUNT_NAME_PRODUCT"               = data.azurerm_storage_account.product_storage.name
      "BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_PRODUCT" = data.azurerm_user_assigned_identity.product_storage_blob_identity.client_id
      "STORAGE_CONTAINER_PRODUCT"                       = "selc-p-product"

      # managed identity referenced by TENANT_REGISTRY_JSON storages.contracts
      "BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_CONTRACT_AR"   = data.azurerm_user_assigned_identity.documents_storage_blob_identity.client_id
      "BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_CONTRACT_PNPG" = data.azurerm_user_assigned_identity.pnpg_documents_storage_blob_identity.client_id

      # tenant registry consumed by selfcare-sdk-tenant (SELC-9668): Mongo, JWT key/audience and contracts storage
      "TENANT_REGISTRY_JSON" = jsonencode({
        for tenant_id, tenant in module.local.config.tenant_registry :
        tenant_id => {
          mongo = {
            account                = "cosmos-${lower(tenant_id)}"
            database               = "selcOnboarding"
            connectionStringEnvVar = "MONGODB_CONNECTION_STRING_${tenant_id}"
          }
          jwt = {
            publicKeyEnvVar = "JWT_PUBLIC_KEY_${tenant_id}"
            session = {
              audience = tenant.jwt_audience
            }
          }
          userRegistry = module.local.config.tenant_credential_resources[tenant_id].userRegistry
          storages = {
            contracts = {
              account    = local.contract_storages[tenant_id].account
              container  = local.contract_storages[tenant_id].container
              pathPrefix = ""
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_CONTRACT_${tenant_id}"
              }
            }
          }
        }
      })
      "SELFCARE_TENANT_STRICT_DATA_ISOLATION" = tostring(module.local.config.strict_tenant_data_isolation)

      "MAIL_DESTINATION_TEST"                              = "false"
      "MAIL_DESTINATION_TEST_ADDRESS"                      = "pectest@pec.pagopa.it"
      "MAIL_TEMPLATE_REGISTRATION_REQUEST_PT_PATH"         = "contracts/template/mail/registration-request-pt/1.0.0.json"
      "MAIL_SENDER_ADDRESS"                                = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/smtp-usr/)"
      "MAIL_SERVER_USERNAME"                               = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/smtp-usr/)"
      "MAIL_SERVER_PASSWORD"                               = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/smtp-psw/)"
      "MAIL_SERVER_HOST"                                   = "smtps.pec.aruba.it"
      "MAIL_SERVER_PORT"                                   = "465"
      "MAIL_TEMPLATE_REGISTRATION_NOTIFICATION_ADMIN_PATH" = "contracts/template/mail/registration-notification-admin/1.0.0.json"
      "MAIL_TEMPLATE_NOTIFICATION_PATH"                    = "contracts/template/mail/onboarding-notification/1.0.0.json"
      "ADDRESS_EMAIL_NOTIFICATION_ADMIN"                   = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/portal-admin-operator-email/)"
      "MAIL_TEMPLATE_COMPLETE_PATH"                        = "contracts/template/mail/onboarding-complete/1.0.0.json"
      "MAIL_TEMPLATE_AGGREGATE_COMPLETE_PATH"              = "contracts/template/mail/onboarding-complete-aggregate/1.0.0.json"
      "MAIL_TEMPLATE_FD_COMPLETE_NOTIFICATION_PATH"        = "contracts/template/mail/onboarding-complete-fd/1.0.0.json"
      "MAIL_TEMPLATE_PT_COMPLETE_PATH"                     = "contracts/template/mail/registration-complete-pt/1.0.0.json"
      "MAIL_TEMPLATE_AUTOCOMPLETE_PATH"                    = "contracts/template/mail/import-massivo-io/1.0.0.json"
      "MAIL_TEMPLATE_DELEGATION_NOTIFICATION_PATH"         = "contracts/template/mail/delegation-notification/1.0.0.json"
      "MAIL_TEMPLATE_REGISTRATION_PATH"                    = "contracts/template/mail/onboarding-request/1.0.4.json"
      "MAIL_TEMPLATE_REGISTRATION_AGGREGATOR_PATH"         = "contracts/template/mail/onboarding-request-aggregator/1.0.2.json"
      "MAIL_TEMPLATE_REJECT_PATH"                          = "contracts/template/mail/onboarding-refused/1.0.0.json"
      "MAIL_TEMPLATE_REGISTRATION_USER_PATH"               = "contracts/template/mail/onboarding-request-admin/1.0.1.json"
      "MAIL_TEMPLATE_USER_COMPLETE_NOTIFICATION_PATH"      = "contracts/template/mail/onboarding-complete-user/1.0.0.json"
      "MAIL_TEMPLATE_CONTRACT_UPDATE_COMPLETE_PATH"        = "contracts/template/mail/contract-update-complete/1.0.0.json"
      "MAIL_TEMPLATE_CONTRACT_UPDATE_REQUEST_PATH"         = "contracts/template/mail/contract-update-request/1.0.0.json"
      "MAIL_TEMPLATE_CONTRACT_UPDATE_CAMPAIGN_PATH"        = "contracts/template/mail/contract-update-campaign/1.0.0.json"
      "MAIL_TEMPLATE_REGISTRATION_USER_NEW_MANAGER_PATH"   = "contracts/template/mail/onboarding-request-manager/1.0.1.json"
      "SELFCARE_ADMIN_NOTIFICATION_URL"                    = "https://selfcare.pagopa.it/dashboard/admin/onboarding/"
      "SELFCARE_URL"                                       = "https://selfcare.pagopa.it"
      "MAIL_ONBOARDING_CONFIRMATION_LINK"                  = "https://selfcare.pagopa.it/onboarding/confirm?jwt="
      "MAIL_USER_CONFIRMATION_LINK"                        = "https://selfcare.pagopa.it/onboarding/confirm?add-user=true&jwt="
      "MAIL_CONTRACT_UPDATE_CONFIRMATION_LINK"             = "https://selfcare.pagopa.it/onboarding/confirm?contract-update=true&jwt="
      "MAIL_ONBOARDING_REJECTION_LINK"                     = "https://selfcare.pagopa.it/onboarding/cancel?jwt="
      "MAIL_ONBOARDING_URL"                                = "https://selfcare.pagopa.it/onboarding/"
      "MS_CORE_URL"                                        = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_USER_URL"                                        = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_DOCUMENT_URL"                                    = "https://selc-${module.local.config.env_short}-document-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_PRODUCT_URL"                                     = "https://selc-${module.local.config.env_short}-product-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_PARTY_REGISTRY_URL"                              = "https://selc-${module.local.config.env_short}-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
      "USER_MS_SEND_MAIL"                                  = "true"
      "EVENT_HUB_BASE_PATH"                                = "https://selc-p-eventhub-ns.servicebus.windows.net"
      "STANDARD_SHARED_ACCESS_KEY_NAME"                    = "selfcare-wo"
      "EVENTHUB_SC_CONTRACTS_SELFCARE_WO_KEY_LC"           = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/eventhub-sc-contracts-selfcare-wo-key-lc/)"
      "STANDARD_TOPIC_NAME"                                = "SC-Contracts"
      "SAP_SHARED_ACCESS_KEY_NAME"                         = "external-interceptor-wo"
      "EVENTHUB_SC_CONTRACTS_SAP_SELFCARE_WO_KEY_LC"       = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/eventhub-sc-contracts-sap-external-interceptor-wo-key-lc/)"
      "SAP_TOPIC_NAME"                                     = "SC-Contracts-SAP"
      "FD_SHARED_ACCESS_KEY_NAME"                          = "external-interceptor-wo"
      "EVENTHUB_SC_CONTRACTS_FD_SELFCARE_WO_KEY_LC"        = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/eventhub-selfcare-fd-external-interceptor-wo-key-lc/)"
      "FD_TOPIC_NAME"                                      = "Selfcare-FD"
      "SAP_ALLOWED_INSTITUTION_TYPE"                       = "PA,GSP,SA,AS,SCP"
      "SAP_ALLOWED_ORIGINS"                                = "IPA,SELC,PDND_INFOCAMERE"
      "STANDARD_NOTIFICATION_RELATED_DOCUMENTS_ENABLED"    = "true"
      "MINUTES_THRESHOLD_FOR_UPDATE_NOTIFICATION"          = "5"
      "BYPASS_CHECK_ORGANIZATION"                          = "false"
      # TEMPORARY SELC-9929: remove when institution-ms supports multiple institution types per product.
      "SKIP_PERSIST_ON_EXISTING_RTP_ONBOARDING"        = "false"
      "PROD_FD_URL"                                    = "https://portale.fideiussionidigitali.it"
      "FD_TOKEN_GRANT_TYPE"                            = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/prod-fd-grant-type/)"
      "FD_TOKEN_CLIENT_ID"                             = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/prod-fd-client-id/)"
      "FD_TOKEN_CLIENT_SECRET"                         = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/prod-fd-client-secret/)"
      "PAGOPA_SIGNATURE_SOURCE"                        = "namirial"
      "ARUBA_SIGN_SERVICE_IDENTITY_TYPE_OTP_AUTH"      = "faPagoPa"
      "ARUBA_SIGN_SERVICE_IDENTITY_OTP_PWD"            = "dsign"
      "ARUBA_SIGN_SERVICE_IDENTITY_USER"               = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/aruba-sign-service-user/)"
      "ARUBA_SIGN_SERVICE_IDENTITY_DELEGATED_USER"     = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/aruba-sign-service-delegated-user/)"
      "ARUBA_SIGN_SERVICE_IDENTITY_DELEGATED_PASSWORD" = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/aruba-sign-service-delegated-psw/)"
      "ARUBA_SIGN_SERVICE_IDENTITY_DELEGATED_DOMAIN"   = "faPagoPa"
      "ARUBA_SIGN_SERVICE_BASE_URL"                    = "https://asbr-pagopa.arubapec.it/ArubaSignService/ArubaSignService"
      "ARUBA_SIGN_SERVICE_REQUEST_TIMEOUT_MS"          = "60000"
      "ARUBA_SIGN_SERVICE_CONNECT_TIMEOUT_MS"          = "60000"
      "NAMIRIAL_BASE_URL"                              = "https://selc-p-namirial-sws-ca.lemonpond-bb0b750e.westeurope.azurecontainerapps.io"
      "NAMIRIAL_SIGN_SERVICE_IDENTITY_USER"            = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/namirial-sign-service-user/)"
      "NAMIRIAL_SIGN_SERVICE_IDENTITY_PASSWORD"        = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/namirial-sign-service-psw/)"
      "EMAIL_SERVICE_AVAILABLE"                        = "true"
      # service tokens issued by Auth through the M2M proxy of the tenant
      "WEBHOOK_BASE_PATH" = "https://selc-p-webhook-ms-ca.lemonpond-bb0b750e.westeurope.azurecontainerapps.io"
      # service tokens issued by Auth through the M2M proxy of each tenant
      "M2M_TOKEN_ENDPOINT_AR"    = data.terraform_remote_state.auth.outputs.m2m_proxy_endpoint
      "M2M_TOKEN_ENDPOINT_PNPG"  = data.terraform_remote_state.auth_pnpg.outputs.m2m_proxy_endpoint
      "M2M_ALLOW_INSECURE_HTTP"  = "true"
      "JWT_PUBLIC_KEY_AR"        = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/jwt-public-key/)"
      "JWT_PUBLIC_KEY_PNPG"      = "@Microsoft.KeyVault(SecretUri=https://selc-p-pnpg-kv.vault.azure.net/secrets/jwt-public-key/)"
      "TENANT_SUPPORTED_TENANTS" = "AR,PNPG"

      # mail per tenant (TenantMailSettings): values copied from the legacy -ar/-pnpg stacks
      "MAIL_SERVER_USERNAME_AR"                               = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/smtp-usr/)"
      "MAIL_SERVER_USERNAME_PNPG"                             = "@Microsoft.KeyVault(SecretUri=https://selc-p-pnpg-kv.vault.azure.net/secrets/smtp-usr/)"
      "MAIL_SERVER_PASSWORD_AR"                               = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/smtp-psw/)"
      "MAIL_SERVER_PASSWORD_PNPG"                             = "@Microsoft.KeyVault(SecretUri=https://selc-p-pnpg-kv.vault.azure.net/secrets/smtp-psw/)"
      "MAIL_SENDER_ADDRESS_AR"                                = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/smtp-usr/)"
      "MAIL_SENDER_ADDRESS_PNPG"                              = "@Microsoft.KeyVault(SecretUri=https://selc-p-pnpg-kv.vault.azure.net/secrets/smtp-usr/)"
      "ADDRESS_EMAIL_NOTIFICATION_ADMIN_AR"                   = "@Microsoft.KeyVault(SecretUri=https://selc-p-kv.vault.azure.net/secrets/portal-admin-operator-email/)"
      "ADDRESS_EMAIL_NOTIFICATION_ADMIN_PNPG"                 = "@Microsoft.KeyVault(SecretUri=https://selc-p-pnpg-kv.vault.azure.net/secrets/portal-admin-operator-email/)"
      "EMAIL_SERVICE_AVAILABLE_AR"                            = "true"
      "EMAIL_SERVICE_AVAILABLE_PNPG"                          = "true"
      "PAGOPA_LOGO_ENABLE_AR"                                 = "true"
      "PAGOPA_LOGO_ENABLE_PNPG"                               = "false"
      "USER_MS_SEND_MAIL_AR"                                  = "true"
      "USER_MS_SEND_MAIL_PNPG"                                = "false"
      "MAIL_TEMPLATE_COMPLETE_PATH_AR"                        = "contracts/template/mail/onboarding-complete/1.0.0.json"
      "MAIL_TEMPLATE_COMPLETE_PATH_PNPG"                      = "resources/templates/email/onboarding_1.0.0.json"
      "MAIL_TEMPLATE_REGISTRATION_PATH_AR"                    = "contracts/template/mail/onboarding-request/1.0.4.json"
      "MAIL_TEMPLATE_REGISTRATION_PATH_PNPG"                  = "contracts/template/mail/onboarding-request/1.0.1.json"
      "MAIL_TEMPLATE_REGISTRATION_AGGREGATOR_PATH_AR"         = "contracts/template/mail/onboarding-request-aggregator/1.0.2.json"
      "MAIL_TEMPLATE_REGISTRATION_AGGREGATOR_PATH_PNPG"       = "contracts/template/mail/onboarding-request-aggregator/1.0.1.json"
      "MAIL_TEMPLATE_REGISTRATION_USER_PATH_AR"               = "contracts/template/mail/onboarding-request-admin/1.0.1.json"
      "MAIL_TEMPLATE_REGISTRATION_USER_PATH_PNPG"             = "contracts/template/mail/onboarding-request-admin/1.0.0.json"
      "MAIL_TEMPLATE_REGISTRATION_USER_NEW_MANAGER_PATH_AR"   = "contracts/template/mail/onboarding-request-manager/1.0.1.json"
      "MAIL_TEMPLATE_REGISTRATION_USER_NEW_MANAGER_PATH_PNPG" = "contracts/template/mail/onboarding-request-manager/1.0.0.json"
      "SELFCARE_ADMIN_NOTIFICATION_URL_AR"                    = "https://selfcare.pagopa.it/dashboard/admin/onboarding/"
      "SELFCARE_ADMIN_NOTIFICATION_URL_PNPG"                  = "https://imprese.notifichedigitali.it/dashboard/admin/onboarding/"
      "SELFCARE_URL_AR"                                       = "https://selfcare.pagopa.it"
      "SELFCARE_URL_PNPG"                                     = "https://imprese.notifichedigitali.it"
      "MAIL_ONBOARDING_CONFIRMATION_LINK_AR"                  = "https://selfcare.pagopa.it/onboarding/confirm?jwt="
      "MAIL_ONBOARDING_CONFIRMATION_LINK_PNPG"                = "https://imprese.notifichedigitali.it/onboarding/confirm?jwt="
      "MAIL_USER_CONFIRMATION_LINK_AR"                        = "https://selfcare.pagopa.it/onboarding/confirm?add-user=true&jwt="
      "MAIL_USER_CONFIRMATION_LINK_PNPG"                      = "https://imprese.notifichedigitali.it/onboarding/confirm?jwt=%s#add-user=true"
      "MAIL_CONTRACT_UPDATE_CONFIRMATION_LINK_AR"             = "https://selfcare.pagopa.it/onboarding/confirm?contract-update=true&jwt="
      "MAIL_CONTRACT_UPDATE_CONFIRMATION_LINK_PNPG"           = "https://imprese.notifichedigitali.it/onboarding/confirm?contract-update=true&jwt="
      "MAIL_ONBOARDING_REJECTION_LINK_AR"                     = "https://selfcare.pagopa.it/onboarding/cancel?jwt="
      "MAIL_ONBOARDING_REJECTION_LINK_PNPG"                   = "https://imprese.notifichedigitali.it/onboarding/cancel?jwt="
      "MAIL_ONBOARDING_URL_AR"                                = "https://selfcare.pagopa.it/onboarding/"
      "MAIL_ONBOARDING_URL_PNPG"                              = "https://imprese.notifichedigitali.it/onboarding/"

      # behaviour flags per tenant (TenantBehaviourSettings): PNPG forces the institution persist and never publishes notifications
      "FORCE_INSTITUTION_PERSIST_AR"   = "false"
      "FORCE_INSTITUTION_PERSIST_PNPG" = "true"
      "NOTIFICATIONS_ENABLED_AR"       = "true"
      "NOTIFICATIONS_ENABLED_PNPG"     = "false"

      # per-tenant URLs required with several tenants: PNPG is served by the AR CAE services, except
      # registry-proxy (still AR-only, PNPG CAE). MS_DOCUMENT_URL_PNPG is a placeholder: PNPG has no
      # document-ms and never calls it
      "MS_CORE_URL_AR"             = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_CORE_URL_PNPG"           = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_USER_URL_AR"             = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_USER_URL_PNPG"           = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_DOCUMENT_URL_AR"         = "https://selc-${module.local.config.env_short}-document-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_DOCUMENT_URL_PNPG"       = "https://selc-${module.local.config.env_short}-pnpg-document-ms-ca.${local.pnpg_private_dns_name_domain}"
      "MS_PRODUCT_URL_AR"          = "https://selc-${module.local.config.env_short}-product-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_PRODUCT_URL_PNPG"        = "https://selc-${module.local.config.env_short}-product-ms-ca.${module.local.config.private_dns_name_domain}"
      "MS_PARTY_REGISTRY_URL_AR"   = "https://selc-${module.local.config.env_short}-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
      "MS_PARTY_REGISTRY_URL_PNPG" = "https://selc-${module.local.config.env_short}-pnpg-party-reg-proxy-ca.${local.pnpg_private_dns_name_domain}"
    }
  }
}

###############################################################################
# DATA SOURCES
###############################################################################
data "terraform_remote_state" "auth" {
  backend = "azurerm"
  config = {
    resource_group_name  = "io-infra-rg"
    storage_account_name = "selcpstinfraterraform"
    container_name       = "azurermstate"
    key                  = "selc.infra.resources.auth.prod-ar.tfstate"
    use_azuread_auth     = true
  }
}

data "terraform_remote_state" "auth_pnpg" {
  backend = "azurerm"
  config = {
    resource_group_name  = "io-infra-rg"
    storage_account_name = "selcpstinfraterraform"
    container_name       = "azurermstate"
    key                  = "selc.infra.resources.auth.prod-pnpg.tfstate"
    use_azuread_auth     = true
  }
}

data "azurerm_storage_account" "product_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}${module.local.config.domain}checkoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-checkout-fe-rg"
}

data "azurerm_storage_account" "documents_storage" {
  name                = "sc${module.local.config.env_short}${module.local.config.location_short}${module.local.config.domain}documentsst01"
  resource_group_name = "selc-${module.local.config.env_short}-documents-storage-rg"
}

data "azurerm_user_assigned_identity" "product_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-product-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

data "azurerm_user_assigned_identity" "documents_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-documents-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

data "azurerm_storage_account" "pnpg_contracts_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}pnpgcheckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "pnpg_documents_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-pnpg-documents-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-pnpg-user-managed-identity-rg"
}

data "azurerm_key_vault" "pnpg" {
  name                = "selc-${module.local.config.env_short}-pnpg-kv"
  resource_group_name = "selc-${module.local.config.env_short}-pnpg-sec-rg"
}

locals {
  # private DNS domain of the PNPG Container Apps Environment (same as the legacy prod-pnpg stack)
  pnpg_private_dns_name_domain = "calmmoss-0be48755.westeurope.azurecontainerapps.io"

  # contracts storage per tenant, referenced by TENANT_REGISTRY_JSON (PNPG: same as the legacy prod-pnpg stack)
  contract_storages = {
    AR = {
      account   = data.azurerm_storage_account.documents_storage.name
      container = "sc-p-documents-blob"
    }
    PNPG = {
      account   = data.azurerm_storage_account.pnpg_contracts_storage.name
      container = "$web"
    }
  }
}

module "onboarding_functions" {
  source = "../../_modules/functions"

  additional_key_vault_ids = {
    pnpg = data.azurerm_key_vault.pnpg.id
  }

  functions_name                            = local.onboarding_functions.name
  subnet_cidr                               = local.onboarding_functions.subnet_cidr
  always_on                                 = local.onboarding_functions.always_on
  service_plan_sku                          = local.onboarding_functions.service_plan_sku
  service_plan_worker_count                 = local.onboarding_functions.service_plan_worker_count
  nat_resource_group_name                   = local.onboarding_functions.nat_resource_group_name
  nat_gateway_name                          = local.onboarding_functions.nat_gateway_name
  vnet_resource_group_name                  = module.local.vnet_resource_group_name
  vnet_name                                 = module.local.vnet_selc_name
  private_endpoint_subnet_name              = "${module.local.config.project}-private-endpoints-snet"
  enable_function_app_public_network_access = var.enable_function_app_public_network_access
  key_vault_id                              = module.local.key_vault_id
  tenant_id                                 = module.local.tenant_id
  replication_type                          = "LRS"
  app_settings                              = local.onboarding_functions.app_settings
  user_assigned_identity_ids = [
    data.azurerm_user_assigned_identity.product_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.documents_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.pnpg_documents_storage_blob_identity.id,
  ]
  location = module.local.config.location
  tags     = module.local.config.tags
}

data "azurerm_public_ip" "pip_outbound" {
  resource_group_name = module.local.config.resource_group_name_vnet
  name                = module.local.config.nat_pip_outbound_name
}

data "azurerm_nat_gateway" "onboarding_functions_nat_gateway" {
  name                = local.onboarding_functions.nat_gateway_name
  resource_group_name = local.onboarding_functions.nat_resource_group_name
}

resource "azurerm_nat_gateway_public_ip_association" "functions_pip_nat_gateway" {
  nat_gateway_id       = data.azurerm_nat_gateway.onboarding_functions_nat_gateway.id
  public_ip_address_id = data.azurerm_public_ip.pip_outbound.id
}

# copy of this Function key in the PNPG Key Vault, read by the PNPG callers (onboarding-ms, onboarding-cdc,
# onboarding-bff) once repointed here; the legacy PNPG Function key keeps the name fn-onboarding-primary-key
resource "azurerm_key_vault_secret" "fn_primary_key_pnpg" {
  name         = "fn-onboarding-ar-primary-key"
  value        = module.onboarding_functions.primary_key
  content_type = "text/plain"
  key_vault_id = data.azurerm_key_vault.pnpg.id
}
