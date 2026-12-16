###############################################################################
# GLOBAL VARIABLES
###############################################################################
module "local" {
  source = "../../_modules/local-env"

  env       = "dev"
  env_short = "d"
  domain    = "pnpg"

  dns_zone_prefix                = "pnpg.dev.selfcare"
  api_dns_zone_prefix            = "api-pnpg.dev.selfcare"
  private_dns_name_domain        = "blackhill-644148c0.westeurope.azurecontainerapps.io"
  container_app_environment_name = "selc-d-pnpg-cae-cp"
  ca_resource_group_name         = "selc-d-container-app-rg"
  container_app_min_replicas     = 0
}

###############################################################################
# DATA SOURCES
###############################################################################
data "azurerm_storage_account" "product_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}pnpgcheckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "product_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-product-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

data "azurerm_storage_account" "web_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}pnpgcheckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "web_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-web-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

###############################################################################
# Dashboard BFF
###############################################################################
locals {
  # set to false to roll back to the legacy PNPG Container App
  pnpg_served_by_ar          = true
  ar_private_dns_name_domain = "whitemoss-eb7ef327.westeurope.azurecontainerapps.io"

  app_settings_dashboard_bff = [
    {
      name  = "TENANT_SUPPORTED_TENANTS"
      value = "PNPG"
    },
    {
      name  = "TENANT_DEFAULT"
      value = "PNPG"
    },
    {
      name = "SELFCARE_TENANT_DATA_ISOLATION"
      value = jsonencode({
        PNPG = {
          jwt = {
            publicKeyEnvVar = "JWT_PUBLIC_KEY_PNPG"
          }
          userRegistry = {
            apiKeyEnvVar = "USER_REGISTRY_API_KEY_PNPG"
          }
          storages = {
            products = {
              account   = data.azurerm_storage_account.product_storage.name
              container = "selc-${module.local.config.env_short}-product"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "PRODUCTS_STORAGE_CLIENT_ID_PNPG"
              }
            }
            institution-logos = {
              account   = data.azurerm_storage_account.web_storage.name
              container = "$web"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "INSTITUTION_LOGOS_STORAGE_CLIENT_ID_PNPG"
              }
            }
          }
          tokenExchange = {
            issuer           = "https://pnpg.dev.selfcare.pagopa.it"
            privateKeyEnvVar = "JWT_TOKEN_EXCHANGE_PRIVATE_KEY_PNPG"
            kidEnvVar        = "JWT_TOKEN_EXCHANGE_KID_PNPG"
            billingUrl       = "https://dev.portalefatturazione.pagopa.it/auth?selfcareToken=<IdentityToken>"
            billingAudience  = "dev.portalefatturazione.pagopa.it"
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
      value = data.azurerm_user_assigned_identity.product_storage_blob_identity.client_id
    },
    {
      name  = "INSTITUTION_LOGOS_STORAGE_CLIENT_ID_PNPG"
      value = data.azurerm_user_assigned_identity.web_storage_blob_identity.client_id
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "b4f-dashboard"
    },
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics -Djava.net.preferIPv4Stack=true -Dnetworkaddress.cache.ttl=30 -Dnetworkaddress.cache.negative.ttl=1"
    },
    {
      name  = "APPLICATIONINSIGHTS_INSTRUMENTATION_LOGGING_LEVEL"
      value = "OFF"
    },
    {
      name  = "B4F_ONBOARDING_LOG_LEVEL"
      value = "DEBUG"
    },
    {
      name  = "REST_CLIENT_LOGGER_LEVEL"
      value = "FULL"
    },
    {
      name  = "PUBLIC_FILE_STORAGE_BASE_URL"
      value = "https://selcdweupnpgcheckoutst01.z6.web.core.windows.net"
    },
    {
      name  = "JWT_ISSUER"
      value = "SPID"
    },
    {
      name  = "REST_CLIENT_READ_TIMEOUT"
      value = "30000"
    },
    {
      name  = "REST_CLIENT_CONNECT_TIMEOUT"
      value = "30000"
    },
    {
      name  = "USER_STATES_FILTER"
      value = "ACTIVE,SUSPENDED"
    },
    {
      name  = "MS_CORE_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_PARTY_PROCESS_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_PARTY_REGISTRY_PROXY_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_USER_GROUP_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-user-group-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_USER_REGISTRY_URL"
      value = "https://api.uat.pdv.pagopa.it/user-registry/v1"
    },
    {
      name  = "JWT_TOKEN_EXCHANGE_DURATION"
      value = "PT15M"
    },
    {
      name  = "SELFCARE_USER_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-user-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "B4F_DASHBOARD_SECURITY_CONNECTOR"
      value = "v2"
    },
    {
      name  = "ONBOARDING_URL"
      value = local.pnpg_served_by_ar ? "https://selc-${module.local.config.env_short}-onboarding-ms-ca.${local.ar_private_dns_name_domain}" : "https://selc-${module.local.config.env_short}-pnpg-onboarding-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "IAM_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-iam-ms-ca.${module.local.config.private_dns_name_domain}"
    },
  ]

  secrets_names_dashboard_bff = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
    "USER_REGISTRY_API_KEY_PNPG"            = "user-registry-api-key"
    "SUPPORT_API_KEY_PNPG"                  = "zendesk-support-api-key"
    "JWT_TOKEN_EXCHANGE_PRIVATE_KEY_PNPG"   = "jwt-exchange-private-key"
    "JWT_TOKEN_EXCHANGE_KID_PNPG"           = "jwt-exchange-kid"
    "JWT_PUBLIC_KEY_PNPG"                   = "jwt-public-key"
  }
}

module "container_app_dashboard_bff_pnpg" {
  source = "../../_modules/container_app_microservice"

  env_short                      = module.local.config.env_short
  resource_group_name            = module.local.config.ca_resource_group_name
  container_app                  = module.local.config.container_app
  container_app_name             = "selc-${module.local.config.env_short}-pnpg-dashboard-backend"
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
    data.azurerm_user_assigned_identity.web_storage_blob_identity.id
  ]
}

###############################################################################
# APIM
###############################################################################

module "apim_api_bff_dashboard_pnpg" {
  source                        = "../../_modules/apim_api"
  apim_name                     = module.local.config.apim_name //"selc-${module.local.config.env_short}-pnpg-apim-v2"
  apim_rg                       = module.local.config.apim_rg
  api_name                      = "selc-${module.local.config.env_short}-pnpg-api-bff-dashboard"
  display_name                  = "BFF PNPG Dashboard API"
  base_path                     = "imprese/dashboard"
  private_dns_name              = "selc-${module.local.config.env_short}-pnpg-dashboard-backend-ca.${module.local.config.private_dns_name_domain}"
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
