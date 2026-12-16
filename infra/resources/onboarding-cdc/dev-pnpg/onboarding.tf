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

data "azurerm_user_assigned_identity" "product_storage_table_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-product-storage-table-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

locals {
  # set to false to roll back to the legacy PNPG Function
  pnpg_served_by_ar = true

  onboarding_cdc_container_app = {
    min_replicas = 0
    max_replicas = 1
    scale_rules = [
      {
        custom = {
          metadata = {
            "desiredReplicas" = "1"
            "start"           = "0 8 * * MON-FRI"
            "end"             = "0 19 * * MON-FRI"
            "timezone"        = "Europe/Rome"
          }
          type = "cron"
        }
        name = "cron-scale-rule"
      }
    ]
    cpu    = 1
    memory = "2Gi"
  }

  onboarding_cdc_app_settings = [
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics -Djava.net.preferIPv4Stack=true -Dnetworkaddress.cache.ttl=30 -Dnetworkaddress.cache.negative.ttl=1"
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "onboarding-cdc"
    },
    {
      name  = "ONBOARDING-CDC-MONGODB-WATCH-ENABLED"
      value = "false"
    },
    {
      name  = "ONBOARDING_FUNCTIONS_URL"
      value = local.pnpg_served_by_ar ? "https://selc-${module.local.config.env_short}-onboarding-fn.azurewebsites.net" : "https://selc-${module.local.config.env_short}-pnpg-onboarding-fn.azurewebsites.net"
    },
    {
      name  = "PARTY_REGISTRY_PROXY_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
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
      value = "PNPG"
    },
    {
      name  = "M2M_TOKEN_ENDPOINT"
      value = "http://selc-${module.local.config.env_short}-pnpg-auth-ms-ca:8082/token/service"
    },
    {
      name  = "M2M_ALLOW_INSECURE_HTTP"
      value = "true"
    }
  ]

  onboarding_cdc_secrets_names = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
    "MONGODB-CONNECTION-STRING"             = "mongodb-connection-string"
    "NOTIFICATION-FUNCTIONS-API-KEY"        = local.pnpg_served_by_ar ? "fn-onboarding-ar-primary-key" : "fn-onboarding-primary-key"
  }

}

module "container_app_onboarding_cdc" {
  source = "../../_modules/container_app_microservice"

  env_short                             = module.local.config.env_short
  resource_group_name                   = module.local.config.ca_resource_group_name
  container_app                         = module.local.config.container_app
  container_app_name                    = "selc-${module.local.config.env_short}-pnpg-onboarding-cdc"
  container_app_environment_name        = module.local.config.container_app_environment_name
  image_name                            = "selfcare-onboarding-cdc"
  image_tag                             = var.image_tag
  app_settings                          = local.onboarding_cdc_app_settings
  secrets_names                         = local.onboarding_cdc_secrets_names
  key_vault_resource_group_name         = module.local.config.key_vault_resource_group_name
  key_vault_name                        = module.local.config.key_vault_name
  probes                                = module.local.config.quarkus_health_probes
  tags                                  = module.local.config.tags
  additional_user_assigned_identity_ids = [data.azurerm_user_assigned_identity.product_storage_table_identity.id]
}
