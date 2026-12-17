###############################################################################
# GLOBAL VARIABLES
###############################################################################
module "local" {
  source = "../../_modules/local-env"

  env       = "dev"
  env_short = "d"
  domain    = "ar"

  dns_zone_prefix                = "dev.selfcare"
  api_dns_zone_prefix            = "api.dev.selfcare"
  private_dns_name_domain        = "whitemoss-eb7ef327.westeurope.azurecontainerapps.io"
  container_app_environment_name = "selc-d-cae-002"
  ca_resource_group_name         = "selc-d-container-app-002-rg"
  container_app_min_replicas     = 0
}

###############################################################################
# Onboarding BFF
###############################################################################
locals {
  image_tag = var.image_tag

  # PNPG is also served by this Container App (SELC-9907): downstream services are reached on the AR CAE,
  # except iam and registry-proxy (still AR-only) that stay on the PNPG CAE; PNPG secrets come from the PNPG Key Vault.
  pnpg_private_dns_name_domain = "blackhill-644148c0.westeurope.azurecontainerapps.io"
  pnpg_key_vault_uri           = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net"

  tenant_registry_onboarding_bff = {
    AR   = { jwt = { publicKeyEnvVar = "JWT_PUBLIC_KEY_AR" } }
    PNPG = { jwt = { publicKeyEnvVar = "JWT_PUBLIC_KEY_PNPG" } }
  }

  app_settings_onboarding_bff = [
    { name = "APPLICATIONINSIGHTS_ROLE_NAME", value = "bff-onboarding" },
    { name = "TENANT_SUPPORTED_TENANTS", value = join(",", keys(local.tenant_registry_onboarding_bff)) },
    # SPID tokens without tenant_id (hub-spid-login) belong to PNPG; AR tokens always carry tenant_id
    { name = "TENANT_DEFAULT", value = "PNPG" },
    { name = "TENANT_MONGODB_REQUIRED", value = "false" },
    { name = "TENANT_REGISTRY_JSON", value = jsonencode(local.tenant_registry_onboarding_bff) },
    { name = "JAVA_TOOL_OPTIONS", value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics" },
    { name = "APPLICATIONINSIGHTS_INSTRUMENTATION_LOGGING_LEVEL", value = "OFF" },
    { name = "B4F_ONBOARDING_LOG_LEVEL", value = "DEBUG" },
    { name = "REST_CLIENT_LOGGER_LEVEL", value = "FULL" },
    { name = "MS_ONBOARDING_URL", value = "https://selc-${module.local.config.env_short}-onboarding-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "MS_CORE_URL", value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "MS_IAM_URL", value = "https://selc-${module.local.config.env_short}-iam-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "USERVICE_PARTY_PROCESS_URL", value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "USERVICE_PARTY_REGISTRY_PROXY_URL", value = "https://selc-${module.local.config.env_short}-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}" },
    { name = "USERVICE_USER_REGISTRY_URL", value = "https://api.uat.pdv.pagopa.it/user-registry/v1" },
    { name = "REST_CLIENT_CONNECT_TIMEOUT", value = "60000" },
    { name = "REST_CLIENT_READ_TIMEOUT", value = "60000" },
    { name = "MS_USER_URL", value = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "ONBOARDING_FUNCTIONS_URL", value = "https://selc-${module.local.config.env_short}-onboarding-fn.azurewebsites.net" },
    { name = "MS_USER_INSTITUTION_URL", value = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "MS_PRODUCT_URL", value = "https://selc-${module.local.config.env_short}-product-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "MS_DOCUMENT_URL", value = "https://selc-${module.local.config.env_short}-document-ms-ca.${module.local.config.private_dns_name_domain}" },
    # PNPG overrides (onboarding-bff.tenant-routing.PNPG.*), same base paths as the AR values
    { name = "MS_CORE_URL_PNPG", value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "USERVICE_PARTY_PROCESS_URL_PNPG", value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "MS_IAM_URL_PNPG", value = "https://selc-${module.local.config.env_short}-pnpg-iam-ms-ca.${local.pnpg_private_dns_name_domain}" },
    { name = "USERVICE_PARTY_REGISTRY_PROXY_URL_PNPG", value = "https://selc-${module.local.config.env_short}-pnpg-party-reg-proxy-ca.${local.pnpg_private_dns_name_domain}" },
    { name = "MS_USER_URL_PNPG", value = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "MS_USER_INSTITUTION_URL_PNPG", value = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "MS_PRODUCT_URL_PNPG", value = "https://selc-${module.local.config.env_short}-product-ms-ca.${module.local.config.private_dns_name_domain}" },
    # Tenant secrets referenced by TENANT_REGISTRY_JSON and by the PNPG PDV key
    { name = "JWT_PUBLIC_KEY_AR", key_vault_secret_id = "https://${module.local.config.key_vault_name}.vault.azure.net/secrets/jwt-public-key" },
    { name = "JWT_PUBLIC_KEY_PNPG", key_vault_secret_id = "${local.pnpg_key_vault_uri}/secrets/jwt-public-key" },
    { name = "USERVICE_USER_REGISTRY_API_KEY_PNPG", key_vault_secret_id = "${local.pnpg_key_vault_uri}/secrets/user-registry-api-key" }
  ]

  secrets_names_onboarding_bff = {
    "USERVICE_USER_REGISTRY_API_KEY"        = "user-registry-api-key"
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
    "JWT_TOKEN_PUBLIC_KEY"                  = "jwt-public-key"
    "ONBOARDING-FUNCTIONS-API-KEY"          = "fn-onboarding-primary-key"
  }
}

###############################################################################
# Onboarding BFF
###############################################################################

module "container_app_onboarding_bff" {
  source = "../../_modules/container_app_microservice"

  env_short                      = module.local.config.env_short
  resource_group_name            = module.local.config.ca_resource_group_name
  container_app                  = module.local.config.container_app
  container_app_name             = "selc-${module.local.config.env_short}-onboarding-bff"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-onboarding-bff"
  image_tag                      = var.image_tag
  app_settings                   = local.app_settings_onboarding_bff
  secrets_names                  = local.secrets_names_onboarding_bff
  key_vault_resource_group_name  = module.local.config.key_vault_resource_group_name
  key_vault_name                 = module.local.config.key_vault_name
  tags                           = module.local.config.tags
}

###############################################################################
# APIM
###############################################################################

module "apim_api_bff_onboarding" {
  source                        = "../../_modules/apim_api"
  apim_name                     = module.local.config.apim_name
  apim_rg                       = module.local.config.apim_rg
  api_name                      = "selc-${module.local.config.env_short}-api-bff-onboarding"
  display_name                  = "BFF Onboarding API"
  base_path                     = "onboarding"
  private_dns_name              = "selc-${module.local.config.env_short}-onboarding-bff-ca.${module.local.config.private_dns_name_domain}"
  dns_zone_prefix               = module.local.config.dns_zone_prefix
  api_dns_zone_prefix           = module.local.config.api_dns_zone_prefix
  external_domain               = "pagopa.it"
  openapi_path                  = "../../../../apps/onboarding-bff/app/src/main/resources/swagger/api-docs.json"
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
