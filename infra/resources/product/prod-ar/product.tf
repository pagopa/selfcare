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

  database_name               = "selcProduct"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
}

module "collection_products" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "products"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true },
    { keys = ["productId", "version"], unique = false }
  ]
}

module "collection_contract_templates" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "contractTemplates"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true },
    { keys = ["productId", "name", "version"], unique = true },
    { keys = ["productId", "name", "version", "createdAt"], unique = false }
  ]
}

# Published workflow definitions: a version never changes
module "collection_workflow_definitions" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "workflowDefinitions"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true }
  ]
}

# Definition used by the new onboardings of each product and workflow type
module "collection_workflow_bindings" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "workflowBindings"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true }
  ]
}


###############################################################################
# Container App
###############################################################################

locals {
  app_settings_product_ms = [
    {
      name                = "MONGODB_CONNECTION_STRING_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/mongodb-connection-string"
    },
    {
      name                = "JWT_PUBLIC_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/jwt-public-key"
    },
    {
      name  = "SERVICE_TOKEN_ENFORCE"
      value = "false"
    },
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics"
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "product-ms"
    },
    {
      name  = "SHARED_ACCESS_KEY_NAME"
      value = "selfcare-wo"
    },
    {
      name  = "PRODUCT_MS_RETRY_MIN_BACKOFF"
      value = 5
    },
    {
      name  = "PRODUCT_MS_RETRY_MAX_BACKOFF"
      value = 60
    },
    {
      name  = "PRODUCT_MS_RETRY"
      value = 3
    },
    {
      name  = "PRODUCT_MS_ONBOARDING_RULES_ALLOWED_WORKFLOW_TYPES_SELC"
      value = "FOR_APPROVE,IMPORT,FOR_APPROVE_PT,FOR_APPROVE_GPU,CONFIRMATION,CONFIRMATION_AGGREGATOR,INCREMENT_REGISTRATION_AGGREGATOR,CONTRACT_WITH_COUNTERSIGNATURE,CONTRACT_REGISTRATION"
    },
    {
      name  = "MONGODB_DATABASE_NAME"
      value = "selcProduct"
    },
    {
      name  = "TENANT_SUPPORTED_TENANTS"
      value = "AR,PNPG"
    },
    {
      name  = "TENANT_STORAGE_MANDATORY_KEYS"
      value = ""
    },
    {
      name = "TENANT_REGISTRY_JSON"
      value = jsonencode({
        for tenant_id, tenant in module.local.config.tenant_registry :
        tenant_id => merge({
          mongo = {
            account                = "cosmos-${lower(tenant_id)}"
            database               = "selcProduct"
            connectionStringEnvVar = "MONGODB_CONNECTION_STRING_${tenant_id}"
          }
          jwt = {
            publicKeyEnvVar = "JWT_PUBLIC_KEY_${tenant_id}"
            session = {
              audience = tenant.jwt_audience
            }
          }
          }, tenant_id == "AR" ? {
          storages = {
            contracts = {
              account    = "documents-storage"
              container  = "sc-${module.local.config.env_short}-documents-blob"
              pathPrefix = ""
              authentication = {
                type                   = "CONNECTION_STRING"
                connectionStringEnvVar = "BLOB_STORAGE_CONNECTION_STRING_CONTRACT_TEMPLATE_AR"
              }
            }
          }
        } : {})
      })
    },
    {
      name  = "BLOB_STORAGE_CONTAINER_CONTRACT_TEMPLATE"
      value = "sc-${module.local.config.env_short}-documents-blob"
    }
  ]

  secrets_names_product_ms = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING"               = "appinsights-connection-string"
    "MONGODB_CONNECTION_STRING_AR"                        = "mongodb-connection-string"
    "JWT_PUBLIC_KEY_AR"                                   = "jwt-public-key"
    "BLOB_STORAGE_CONNECTION_STRING_CONTRACT_TEMPLATE_AR" = "documents-storage-connection-string"
  }
}

module "container_app_product_ms" {
  source = "../../_modules/container_app_microservice"

  env_short                      = module.local.config.env_short
  resource_group_name            = module.local.config.ca_resource_group_name
  container_app                  = module.local.config.container_app
  container_app_name             = "${module.local.config.project}-product-ms"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-product-ms"
  image_tag                      = var.image_tag
  app_settings                   = local.app_settings_product_ms
  secrets_names                  = local.secrets_names_product_ms
  key_vault_resource_group_name  = module.local.config.key_vault_resource_group_name
  key_vault_name                 = module.local.config.key_vault_name
  probes                         = module.local.config.quarkus_health_probes
  tags                           = module.local.config.tags
}
