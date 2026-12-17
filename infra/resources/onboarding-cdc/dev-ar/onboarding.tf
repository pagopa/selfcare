
###############################################################################
# DATA SOURCES
###############################################################################
data "azurerm_storage_account" "product_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}archeckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "product_storage_table_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-product-storage-table-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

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

locals {
  app_settings_onboarding_cdc = [
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics",
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "onboarding-cdc",
    },
    {
      name  = "ONBOARDING_FUNCTIONS_URL"
      value = "https://selc-${module.local.config.env_short}-onboarding-fn.azurewebsites.net"
    },
    {
      name  = "ONBOARDING-CDC-MONGODB-WATCH-ENABLED"
      value = "true"
    },
    {
      name  = "ONBOARDING-CDC-MINUTES-THRESHOLD-FOR-UPDATE-NOTIFICATION"
      value = "5"
    },
    {
      name  = "PARTY_REGISTRY_PROXY_URL"
      value = "https://selc-${module.local.config.env_short}-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "AZURE_STORAGE_ACCOUNT_NAME"
      value = data.azurerm_storage_account.product_storage.name
    },
    {
      name  = "AZURE_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.product_storage_table_identity.client_id
    },
    {
      name  = "ONBOARDING_CDC_TENANT"
      value = "AR"
    },
    {
      name  = "M2M_TOKEN_ENDPOINT"
      value = "http://selc-${module.local.config.env_short}-auth-ms-ca:8082/token/service"
    },
    {
      name  = "M2M_ALLOW_INSECURE_HTTP"
      value = "true"
    }
  ]

  secrets_names_onboarding_cdc = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
    "MONGODB-CONNECTION-STRING"             = "mongodb-connection-string"
    "NOTIFICATION-FUNCTIONS-API-KEY"        = "fn-onboarding-primary-key"
  }

}

module "container_app_onboarding_cdc" {
  source = "../../_modules/container_app_microservice"

  env_short                             = module.local.config.env_short
  resource_group_name                   = module.local.config.ca_resource_group_name
  container_app                         = module.local.config.container_app
  container_app_name                    = "selc-${module.local.config.env_short}-onboarding-cdc"
  container_app_environment_name        = module.local.config.container_app_environment_name
  image_name                            = "selfcare-onboarding-cdc"
  image_tag                             = var.image_tag
  app_settings                          = local.app_settings_onboarding_cdc
  secrets_names                         = local.secrets_names_onboarding_cdc
  key_vault_resource_group_name         = module.local.config.key_vault_resource_group_name
  key_vault_name                        = module.local.config.key_vault_name
  probes                                = module.local.config.quarkus_health_probes
  tags                                  = module.local.config.tags
  additional_user_assigned_identity_ids = [data.azurerm_user_assigned_identity.product_storage_table_identity.id]

}
