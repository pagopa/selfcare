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
# CosmosDB
###############################################################################

module "cosmosdb" {
  source = "../../_modules/cosmosdb_database"

  database_name               = "selcIam"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
}

module "collection_iam_user" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "userClaims"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true },
    { keys = ["email"], unique = true }
  ]

  depends_on = [module.cosmosdb]
}

module "collection_iam_roles" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "roles"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true }
  ]

  depends_on = [module.cosmosdb]
}

###############################################################################
# Container App
###############################################################################

locals {
  tenant_id_iam_ms = upper(module.local.config.domain)

  app_settings_iam_ms = [
    {
      name                = "MONGODB_CONNECTION_STRING_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/mongodb-connection-string"
    },
    {
      name                = "JWT_PUBLIC_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/jwt-public-key"
    },
    {
      name                = "SELFCARE_DATA_ENCRIPTION_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/selfcare-data-encryption-key"
    },
    {
      name                = "SELFCARE_DATA_ENCRIPTION_IV_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/selfcare-data-encryption-iv"
    },
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics"
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "iam-ms"
    },
    {
      name = "TENANT_REGISTRY_JSON"
      value = jsonencode({
        for tenant_id, tenant in module.local.config.tenant_registry :
        tenant_id => {
          mongo = {
            account                = "cosmos-${lower(tenant_id)}"
            database               = module.cosmosdb.database_name
            connectionStringEnvVar = "MONGODB_CONNECTION_STRING_${tenant_id}"
          }
          jwt = {
            publicKeyEnvVar = "JWT_PUBLIC_KEY_${tenant_id}"
          }
        }
      })
    },
    {
      name  = "TENANT_SUPPORTED_TENANTS"
      value = "AR,PNPG"
    },
    {
      name  = "TENANT_DEFAULT"
      value = local.tenant_id_iam_ms
    },
    {
      # Tenant of SPID tokens without tenant_id claim (selfcare-sdk-security).
      name  = "DEFAULT_TENANT"
      value = local.tenant_id_iam_ms
    },
    {
      # Not every internal caller sends X-Tenant-Id yet:
      # requests without tenant fall back to TENANT_DEFAULT.
      name  = "TENANT_ENFORCEMENT_ENABLED"
      value = "false"
    },
    {
      name  = "SELFCARE_TENANT_STRICT_DATA_ISOLATION"
      value = tostring(module.local.config.strict_tenant_data_isolation)
    },
    {
      name  = "SHARED_ACCESS_KEY_NAME"
      value = "selfcare-wo"
    },
    {
      name  = "IAM_MS_RETRY_MIN_BACKOFF"
      value = 5
    },
    {
      name  = "IAM_MS_RETRY_MAX_BACKOFF"
      value = 60
    },
    {
      name  = "IAM_MS_RETRY"
      value = 3
    },
    {
      name  = "INSTITUTION_API_URL"
      value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    }
  ]

  secrets_names_iam_ms = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING"                  = "appinsights-connection-string"
    "SELFCARE_DATA_ENCRIPTION_KEY_${local.tenant_id_iam_ms}" = "selfcare-data-encryption-key"
    "SELFCARE_DATA_ENCRIPTION_IV_${local.tenant_id_iam_ms}"  = "selfcare-data-encryption-iv"
    "MONGODB_CONNECTION_STRING_${local.tenant_id_iam_ms}"    = "mongodb-connection-string"
    "JWT_PUBLIC_KEY_${local.tenant_id_iam_ms}"               = "jwt-public-key"
  }
}

module "container_app_iam_ms" {
  source = "../../_modules/container_app_microservice"

  env_short                      = module.local.config.env_short
  resource_group_name            = module.local.config.ca_resource_group_name
  container_app                  = module.local.config.container_app
  container_app_name             = "${module.local.config.project}-iam-ms"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-iam-ms"
  image_tag                      = var.image_tag
  app_settings                   = local.app_settings_iam_ms
  secrets_names                  = local.secrets_names_iam_ms
  key_vault_resource_group_name  = module.local.config.key_vault_resource_group_name
  key_vault_name                 = module.local.config.key_vault_name
  probes                         = module.local.config.quarkus_health_probes
  tags                           = module.local.config.tags
}
