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
# COSMOS DB
###############################################################################


module "cosmosdb" {
  source = "../../_modules/cosmosdb_database"

  database_name               = "selcUserGroup"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  max_throughput              = 10000
}

module "collection_user_groups" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "UserGroups"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    {
      keys   = ["_id"]
      unique = true
    },
    {
      keys   = ["institutionId"]
      unique = false
    },
    {
      keys   = ["parentInstitutionId"]
      unique = false
    },
    {
      keys   = ["productId"]
      unique = false
    },
    {
      keys   = ["members"]
      unique = false
    },
    {
      keys   = ["name"]
      unique = false
    }
  ]
}

###############################################################################
# Container App
###############################################################################

data "azurerm_user_assigned_identity" "internal_events_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-internal-events-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-internal-events-rg"
}

locals {
  app_settings_user_groups_ms = [
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics"
    },
    {
      name  = "APPLICATIONINSIGHTS_INSTRUMENTATION_LOGGING_LEVEL"
      value = "OFF"
    },
    {
      name  = "MS_USER_GROUP_LOG_LEVEL"
      value = "INFO"
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "ms-user-group"
    },
    {
      name  = "INTERNALEVENTS_ENABLED"
      value = "true"
    },
    {
      name  = "INTERNALEVENTS_NAMESPACE"
      value = "selc-${module.local.config.env_short}-${module.local.config.domain}-internal-events.servicebus.windows.net"
    },
    {
      name  = "INTERNALEVENTS_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.internal_events_identity.client_id
    },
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
      name  = "SELFCARE_TENANT_DATA_ISOLATION"
      value = "{\"AR\":{\"mongo\":{\"account\":\"cosmos-ar\",\"database\":\"selcUserGroup\",\"connectionStringEnvVar\":\"MONGODB_CONNECTION_STRING_AR\"},\"jwt\":{\"publicKeyEnvVar\":\"JWT_PUBLIC_KEY_AR\"},\"storages\":{}},\"PNPG\":{\"mongo\":{\"account\":\"cosmos-pnpg\",\"database\":\"selcUserGroup\",\"connectionStringEnvVar\":\"MONGODB_CONNECTION_STRING_PNPG\"},\"jwt\":{\"publicKeyEnvVar\":\"JWT_PUBLIC_KEY_PNPG\"},\"storages\":{}}}"
    },
    # PNPG secrets read from the PNPG Key Vault
    {
      name                = "MONGODB_CONNECTION_STRING_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/mongodb-connection-string"
    },
    {
      name                = "JWT_PUBLIC_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/jwt-public-key"
    }
  ]

  secrets_names_user_group_ms = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
    "MONGODB_CONNECTION_STRING_AR"          = "mongodb-connection-string"
    "JWT_PUBLIC_KEY_AR"                     = "jwt-public-key"
  }
}

module "container_app_user_group_ms" {
  source = "../../_modules/container_app_microservice"

  env_short                      = module.local.config.env_short
  resource_group_name            = module.local.config.ca_resource_group_name
  container_app                  = module.local.config.container_app
  container_app_name             = "selc-${module.local.config.env_short}-user-group"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-user-group-ms"
  image_tag                      = var.image_tag
  app_settings                   = local.app_settings_user_groups_ms
  secrets_names                  = local.secrets_names_user_group_ms
  key_vault_resource_group_name  = module.local.config.key_vault_resource_group_name
  key_vault_name                 = module.local.config.key_vault_name
  tags                           = module.local.config.tags
  additional_user_assigned_identity_ids = [
    data.azurerm_user_assigned_identity.internal_events_identity.id,
  ]
}
