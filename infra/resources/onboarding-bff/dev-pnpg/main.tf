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
# Onboarding BFF
###############################################################################
locals {
  image_tag = var.image_tag

  app_settings_onboarding_bff = [
    { name = "APPLICATIONINSIGHTS_ROLE_NAME", value = "bff-onboarding" },
    { name = "TENANT_SUPPORTED_TENANTS", value = "PNPG" },
    { name = "TENANT_DEFAULT", value = "PNPG" },
    { name = "JAVA_TOOL_OPTIONS", value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics" },
    { name = "APPLICATIONINSIGHTS_INSTRUMENTATION_LOGGING_LEVEL", value = "OFF" },
    { name = "B4F_ONBOARDING_LOG_LEVEL", value = "DEBUG" },
    { name = "REST_CLIENT_LOGGER_LEVEL", value = "FULL" },
    { name = "MS_ONBOARDING_URL", value = "https://selc-${module.local.config.env_short}-pnpg-onboarding-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "MS_CORE_URL", value = "https://selc-${module.local.config.env_short}-pnpg-institution-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "MS_IAM_URL", value = "https://selc-${module.local.config.env_short}-pnpg-iam-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "USERVICE_PARTY_PROCESS_URL", value = "https://selc-${module.local.config.env_short}-pnpg-institution-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "USERVICE_PARTY_REGISTRY_PROXY_URL", value = "https://selc-${module.local.config.env_short}-pnpg-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}" },
    { name = "USERVICE_USER_REGISTRY_URL", value = "https://api.uat.pdv.pagopa.it/user-registry/v1" },
    { name = "REST_CLIENT_CONNECT_TIMEOUT", value = "60000" },
    { name = "REST_CLIENT_READ_TIMEOUT", value = "60000" },
    { name = "MS_USER_URL", value = "https://selc-${module.local.config.env_short}-pnpg-user-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "ONBOARDING_FUNCTIONS_URL", value = "https://selc-d-pnpg-onboarding-fn.azurewebsites.net" },
    { name = "MS_USER_INSTITUTION_URL", value = "https://selc-${module.local.config.env_short}-pnpg-user-ms-ca.${module.local.config.private_dns_name_domain}" },
    { name = "MS_PRODUCT_URL", value = "https://selc-${module.local.config.env_short}-pnpg-product-ms-ca.${module.local.config.private_dns_name_domain}" }
  ]

  secrets_names_onboarding_bff = {
    "USERVICE_USER_REGISTRY_API_KEY"        = "user-registry-api-key"
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
    "JWT_TOKEN_PUBLIC_KEY"                  = "jwt-public-key"
    "ONBOARDING-FUNCTIONS-API-KEY"          = "fn-onboarding-primary-key"
  }
}
module "container_app_onboarding_bff_pnpg" {
  source = "../../_modules/container_app_microservice"

  env_short                      = module.local.config.env_short
  resource_group_name            = module.local.config.ca_resource_group_name
  container_app                  = module.local.config.container_app
  container_app_name             = "selc-${module.local.config.env_short}-pnpg-onboarding-bff"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-onboarding-bff"
  image_tag                      = var.image_tag
  # image_tag                      = "sha-8f9614e"
  app_settings                  = local.app_settings_onboarding_bff
  secrets_names                 = local.secrets_names_onboarding_bff
  key_vault_resource_group_name = module.local.config.key_vault_resource_group_name
  key_vault_name                = module.local.config.key_vault_name
  tags                          = module.local.config.tags
}

###############################################################################
# APIM
###############################################################################

locals {
  # set to false to roll back to the legacy PNPG Container App
  pnpg_served_by_ar           = true
  ar_private_dns_name_domain  = "whitemoss-eb7ef327.westeurope.azurecontainerapps.io"
  onboarding_bff_pnpg_backend = local.pnpg_served_by_ar ? "selc-${module.local.config.env_short}-onboarding-bff-ca.${local.ar_private_dns_name_domain}" : "selc-${module.local.config.env_short}-pnpg-onboarding-bff-ca.${module.local.config.private_dns_name_domain}"
}

module "apim_api_bff_onboarding_pnpg" {
  source                        = "../../_modules/apim_api"
  apim_name                     = module.local.config.apim_name //"selc-${module.local.config.env_short}-pnpg-apim-v2"
  apim_rg                       = module.local.config.apim_rg
  api_name                      = "selc-${module.local.config.env_short}-pnpg-api-bff-onboarding"
  display_name                  = "BFF PNPG Onboarding API"
  base_path                     = "imprese/onboarding"
  private_dns_name              = local.onboarding_bff_pnpg_backend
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
