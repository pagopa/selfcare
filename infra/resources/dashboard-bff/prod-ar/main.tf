###############################################################################
# GLOBAL VARIABLES
###############################################################################
module "local" {
  source = "../../_modules/local-env"

  env       = "prod"
  env_short = "p"
  domain    = "ar"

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
# DATA SOURCES
###############################################################################
data "azurerm_storage_account" "product_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}archeckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "product_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-product-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

data "azurerm_storage_account" "web_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}archeckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "web_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-web-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

locals {
  app_settings_dashboard_bff = [
    {
      name  = "TENANT_SUPPORTED_TENANTS"
      value = "AR,PNPG"
    },
    {
      # SPID tokens without tenant_id (hub-spid-login) belong to PNPG; AR tokens always carry tenant_id
      name  = "TENANT_DEFAULT"
      value = "PNPG"
    },
    {
      name = "SELFCARE_TENANT_DATA_ISOLATION"
      value = jsonencode({
        AR = {
          jwt = {
            publicKeyEnvVar = "JWT_PUBLIC_KEY_AR"
          }
          userRegistry = {
            apiKeyEnvVar = "USER_REGISTRY_API_KEY_AR"
          }
          storages = {
            products = {
              account   = data.azurerm_storage_account.product_storage.name
              container = "selc-${module.local.config.env_short}-product"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "PRODUCTS_STORAGE_CLIENT_ID_AR"
              }
            }
            institution-logos = {
              account   = data.azurerm_storage_account.web_storage.name
              container = "$web"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "INSTITUTION_LOGOS_STORAGE_CLIENT_ID_AR"
              }
            }
          }
          tokenExchange = {
            issuer           = "https://selfcare.pagopa.it"
            privateKeyEnvVar = "JWT_TOKEN_EXCHANGE_PRIVATE_KEY_AR"
            kidEnvVar        = "JWT_TOKEN_EXCHANGE_KID_AR"
            billingUrl       = "https://portalefatturazione.pagopa.it/auth?selfcareToken=<IdentityToken>"
            billingAudience  = "portalefatturazione.pagopa.it"
          }
          support = {
            apiKeyEnvVar = "SUPPORT_API_KEY_AR"
            redirectUri  = "https://selfcare.assistenza.pagopa.it/hc/it/requests/new"
            organization = "_users_hc_selfcare"
          }
        }
        # PNPG tenant: values copied from the dedicated prod-pnpg deploy
        PNPG = {
          jwt = {
            publicKeyEnvVar = "JWT_PUBLIC_KEY_PNPG"
          }
          userRegistry = {
            apiKeyEnvVar = "USER_REGISTRY_API_KEY_PNPG"
          }
          storages = {
            products = {
              account   = data.azurerm_storage_account.pnpg_checkout_storage.name
              container = "selc-${module.local.config.env_short}-product"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "PRODUCTS_STORAGE_CLIENT_ID_PNPG"
              }
            }
            institution-logos = {
              account   = data.azurerm_storage_account.pnpg_checkout_storage.name
              container = "$web"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "INSTITUTION_LOGOS_STORAGE_CLIENT_ID_PNPG"
              }
            }
          }
          tokenExchange = {
            issuer           = "https://pnpg.selfcare.pagopa.it"
            privateKeyEnvVar = "JWT_TOKEN_EXCHANGE_PRIVATE_KEY_PNPG"
            kidEnvVar        = "JWT_TOKEN_EXCHANGE_KID_PNPG"
            billingUrl       = "https://portalefatturazione.pagopa.it/auth?selfcareToken=<IdentityToken>"
            billingAudience  = "portalefatturazione.pagopa.it"
          }
          support = {
            apiKeyEnvVar = "SUPPORT_API_KEY_PNPG"
            redirectUri  = "https://send.assistenza.pagopa.it/hc/it/requests/new"
            organization = "_users_hc_send"
          }
        }
      })
    },
    {
      name  = "PRODUCTS_STORAGE_CLIENT_ID_PNPG"
      value = data.azurerm_user_assigned_identity.pnpg_product_storage_blob_identity.client_id
    },
    {
      name  = "INSTITUTION_LOGOS_STORAGE_CLIENT_ID_PNPG"
      value = data.azurerm_user_assigned_identity.pnpg_web_storage_blob_identity.client_id
    },
    # PNPG secrets read from the PNPG Key Vault
    {
      name                = "JWT_PUBLIC_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/jwt-public-key"
    },
    {
      name                = "USER_REGISTRY_API_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/user-registry-api-key"
    },
    {
      name                = "SUPPORT_API_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/zendesk-support-api-key"
    },
    {
      name                = "JWT_TOKEN_EXCHANGE_PRIVATE_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/jwt-exchange-private-key"
    },
    {
      name                = "JWT_TOKEN_EXCHANGE_KID_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/jwt-exchange-kid"
    },
    {
      name  = "PRODUCTS_STORAGE_CLIENT_ID_AR"
      value = data.azurerm_user_assigned_identity.product_storage_blob_identity.client_id
    },
    {
      name  = "INSTITUTION_LOGOS_STORAGE_CLIENT_ID_AR"
      value = data.azurerm_user_assigned_identity.web_storage_blob_identity.client_id
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "b4f-dashboard"
    },
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics"
    },
    {
      name  = "APPLICATIONINSIGHTS_INSTRUMENTATION_LOGGING_LEVEL"
      value = "OFF"
    },
    {
      name  = "B4F_ONBOARDING_LOG_LEVEL"
      value = "INFO"
    },
    {
      name  = "REST_CLIENT_LOGGER_LEVEL"
      value = "FULL"
    },
    {
      name  = "PUBLIC_FILE_STORAGE_BASE_URL"
      value = "https://selcpcheckoutsa.z6.web.core.windows.net"
    },
    {
      name  = "PAGO_PA_BACKOFFICE_URL"
      value = "https://api.platform.pagopa.it/apiconfig/auth/api/v1"
    },
    {
      name  = "REST_CLIENT_READ_TIMEOUT"
      value = "45000"
    },
    {
      name  = "REST_CLIENT_CONNECT_TIMEOUT"
      value = "45000"
    },
    {
      name  = "USER_STATES_FILTER"
      value = "ACTIVE,SUSPENDED"
    },
    {
      name  = "MS_CORE_URL"
      value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_PARTY_PROCESS_URL"
      value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_PARTY_REGISTRY_PROXY_URL"
      value = "https://selc-${module.local.config.env_short}-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_USER_GROUP_URL"
      value = "https://selc-${module.local.config.env_short}-user-group-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_USER_REGISTRY_URL"
      value = "https://api.pdv.pagopa.it/user-registry/v1"
    },
    {
      name  = "JWT_TOKEN_EXCHANGE_DURATION"
      value = "PT15M"
    },
    {
      name  = "SELFCARE_USER_URL"
      value = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "B4F_DASHBOARD_SECURITY_CONNECTOR"
      value = "v2"
    },
    {
      name  = "ONBOARDING_URL"
      value = "https://selc-${module.local.config.env_short}-onboarding-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "FEATURE_VIEWCONTRACT_ENABLED"
      value = "true"
    },
    {
      name  = "IAM_URL"
      value = "https://selc-${module.local.config.env_short}-iam-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "DOCUMENT_URL"
      value = "https://selc-${module.local.config.env_short}-document-ms-ca.${module.local.config.private_dns_name_domain}"
    },
  ]

  secrets_names_dashboard_bff = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
    "BACKOFFICE_PAGO_PA_API_KEY"            = "pagopa-backoffice-api-key"
    "USER_REGISTRY_API_KEY_AR"              = "user-registry-api-key"
    "SUPPORT_API_KEY_AR"                    = "zendesk-support-api-key"
    "JWT_TOKEN_EXCHANGE_PRIVATE_KEY_AR"     = "jwt-exchange-private-key"
    "JWT_TOKEN_EXCHANGE_KID_AR"             = "jwt-exchange-kid"
    "JWT_PUBLIC_KEY_AR"                     = "jwt-public-key"
  }
}

data "azurerm_storage_account" "pnpg_checkout_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}pnpgcheckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "pnpg_product_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-pnpg-product-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-pnpg-user-managed-identity-rg"
}

data "azurerm_user_assigned_identity" "pnpg_web_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-pnpg-web-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-pnpg-user-managed-identity-rg"
}

###############################################################################
# Dashboard BFF
###############################################################################

module "container_app_dashboard_bff" {
  source = "../../_modules/container_app_microservice"

  env_short           = module.local.config.env_short
  resource_group_name = module.local.config.ca_resource_group_name
  container_app = merge(module.local.config.container_app, {
    scale_rules = concat(module.local.config.container_app.scale_rules, [
      {
        name = "http-scale-rule"
        custom = {
          type = "http"
          metadata = {
            concurrentRequests = "50"
          }
        }
      }
    ])
  })
  container_app_name             = "selc-${module.local.config.env_short}-dashboard-backend"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-dashboard-backend"
  image_tag                      = var.image_tag
  app_settings                   = local.app_settings_dashboard_bff
  secrets_names                  = local.secrets_names_dashboard_bff
  key_vault_resource_group_name  = module.local.config.key_vault_resource_group_name
  key_vault_name                 = module.local.config.key_vault_name
  tags                           = module.local.config.tags
  additional_user_assigned_identity_ids = [
    data.azurerm_user_assigned_identity.product_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.web_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.pnpg_product_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.pnpg_web_storage_blob_identity.id
  ]
}

###############################################################################
# APIM
###############################################################################

module "apim_api_bff_dashboard" {
  source                        = "../../_modules/apim_api"
  apim_name                     = module.local.config.apim_name
  apim_rg                       = module.local.config.apim_rg
  api_name                      = "selc-${module.local.config.env_short}-api-bff-dashboard"
  display_name                  = "BFF Dashboard API"
  base_path                     = "dashboard"
  private_dns_name              = "selc-${module.local.config.env_short}-dashboard-backend-ca.${module.local.config.private_dns_name_domain}"
  dns_zone_prefix               = module.local.config.dns_zone_prefix
  api_dns_zone_prefix           = module.local.config.api_dns_zone_prefix
  external_domain               = "pagopa.it"
  openapi_path                  = "../../../../apps/dashboard-bff/src/main/resources/swagger/api-docs.json"
  tenant_ids                    = module.local.config.tenant_ids
  tenant_hosts                  = module.local.config.tenant_hosts
  tenant_enforcement_enabled    = true
  tenant_jwt_audiences          = module.local.config.tenant_jwt_audiences
  jwt_tenant_resolution_enabled = false
  allowed_headers = [
    "Authorization",
    "Content-Type",
    "Accept",
    "traceparent",
    "tracestate"
  ]
}
