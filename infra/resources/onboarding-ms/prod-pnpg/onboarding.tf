###############################################################################
# GLOBAL VARIABLES
###############################################################################
module "local" {
  source = "../../_modules/local-env"

  env             = "prod"
  env_short       = "p"
  domain          = "pnpg"
  external_domain = "it"

  dns_zone_prefix                = "imprese.notifichedigitali"
  api_dns_zone_prefix            = "api-pnpg.selfcare"
  private_dns_name_domain        = "calmmoss-0be48755.westeurope.azurecontainerapps.io"
  container_app_environment_name = "selc-p-pnpg-cae-cp"
  ca_resource_group_name         = "selc-p-container-app-rg"
  container_app_min_replicas     = 2
  container_app_max_replicas     = 5
  container_app_desired_replicas = "3"
  container_app_cpu              = 1.25
  container_app_memory           = "2.5Gi"
}
module "cosmosdb" {
  source = "../../_modules/cosmosdb_database"

  database_name               = "selcOnboarding"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
}

module "collection_onboardings" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "onboardings"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true },
    { keys = ["createdAt"], unique = false },
    { keys = ["origin"], unique = false },
    { keys = ["originId"], unique = false },
    { keys = ["taxCode"], unique = false },
    { keys = ["subunitCode"], unique = false },
    { keys = ["productId"], unique = false },
    { keys = ["status"], unique = false },
    { keys = ["activatedAt"], unique = false },
    { keys = ["deletedAt"], unique = false },
    { keys = ["institution.taxCode"], unique = false },
    { keys = ["institution.originId"], unique = false },
    { keys = ["institution.id"], unique = false },
    { keys = ["pendingCommand.state"], unique = false },
    { keys = ["pendingCommand.recordedAt"], unique = false }
  ]
}

# Queue and history of the commands run by onboarding-worker
module "collection_workflow_executions" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "workflowExecutions"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  # The release identity cannot create locks on the PNPG account
  lock_enable = false

  indexes = [
    { keys = ["_id"], unique = true },
    { keys = ["status"], unique = false },
    { keys = ["nextAttemptAt"], unique = false },
    { keys = ["onboardingId"], unique = false },
    { keys = ["createdAt"], unique = false }
  ]
}

module "collection_tokens" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "tokens"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true },
    { keys = ["createdAt"], unique = false }
  ]
}

resource "random_password" "encryption_key" {
  length  = 32
  special = false

  keepers = {
    version = 1
  }

  lifecycle {
    ignore_changes = all
  }
}

resource "random_password" "encryption_iv" {
  length  = 12
  special = false

  keepers = {
    version = 1
  }

  lifecycle {
    ignore_changes = all
  }
}

resource "azurerm_key_vault_secret" "encryption_iv_secret" {
  name         = "onboarding-data-encryption-iv"
  value        = random_password.encryption_iv.result
  content_type = "text/plain"

  key_vault_id = module.local.key_vault_id

  lifecycle {
    ignore_changes  = all
    prevent_destroy = true
  }
}

resource "azurerm_key_vault_secret" "encryption_key_secret" {
  name         = "onboarding-data-encryption-key"
  value        = random_password.encryption_key.result
  content_type = "text/plain"

  key_vault_id = module.local.key_vault_id

  lifecycle {
    ignore_changes  = all
    prevent_destroy = true
  }
}

###############################################################################
# DATA SOURCES
###############################################################################
data "azurerm_storage_account" "product_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}pnpgcheckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "cae_identity" {
  name                = "${module.local.config.container_app_environment_name}-managed_identity"
  resource_group_name = module.local.config.ca_resource_group_name
}

data "azurerm_user_assigned_identity" "product_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-product-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}


###############################################################################
# LOCAL VARIABLES
###############################################################################
locals {
  app_settings_onboarding_ms = [
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics -Djava.net.preferIPv4Stack=true -Dnetworkaddress.cache.ttl=30 -Dnetworkaddress.cache.negative.ttl=1"
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "onboarding-ms"
    },
    {
      name  = "USER_REGISTRY_URL"
      value = "https://api.pdv.pagopa.it/user-registry/v1"
    },
    {
      name  = "ONBOARDING_FUNCTIONS_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-onboarding-fn.azurewebsites.net"
    },
    {
      name  = "STORAGE_CONTAINER_PRODUCT"
      value = "selc-${module.local.config.env_short}-product"
    },
    {
      name  = "MS_CORE_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_PARTY_REGISTRY_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "SIGNATURE_VALIDATION_ENABLED"
      value = "false"
    },
    {
      name  = "MS_USER_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-user-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "ONBOARDING-UPDATE-USER-REQUESTER"
      value = "true"
    },
    {
      name  = "ONBOARDING-REQUIRED-DOCUMENTS-ENABLED"
      value = "false"
    },
    {
      name  = "ONBOARDING_ALLOWED_INSTITUTIONS_PRODUCTS"
      value = "prod-pn-pg"
    },
    {
      name  = "MS_PRODUCT_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-product-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "AZURE_STORAGE_ACCOUNT_NAME"
      value = data.azurerm_storage_account.product_storage.name
    },
    {
      name  = "AZURE_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.product_storage_blob_identity.client_id
    },
    {
      name  = "TENANT_SUPPORTED_TENANTS"
      value = "PNPG"
    },
    {
      name  = "TENANT_REGISTRY_JSON"
      value = "{\"PNPG\": {\"mongo\": {\"account\": \"cosmos-pnpg\",\"database\": \"selcOnboarding\",\"connectionStringEnvVar\": \"MONGODB_CONNECTION_STRING_PNPG\"},\"jwt\": {\"publicKeyEnvVar\": \"JWT_PUBLIC_KEY_PNPG\"}, \"storages\":{\"products\":{\"account\":\"${data.azurerm_storage_account.product_storage.name}\",\"container\":\"selc-${module.local.config.env_short}-product\",\"pathPrefix\":\"\",\"authentication\":{\"type\":\"MANAGED_IDENTITY\",\"managedIdentityClientIdEnvVar\":\"AZURE_CLIENT_ID\"}}}}}"
    }
  ]

  onboarding_ms_secrets_names = {
    "JWT_PUBLIC_KEY_PNPG"                   = "jwt-public-key"
    "JWT_BEARER_TOKEN"                      = "jwt-bearer-token-functions"
    "MONGODB_CONNECTION_STRING_PNPG"        = "mongodb-connection-string"
    "USER-REGISTRY-API-KEY"                 = "user-registry-api-key"
    "ONBOARDING-FUNCTIONS-API-KEY"          = "fn-onboarding-primary-key"
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
  }


}

module "container_app_onboarding_ms" {
  source = "../../_modules/container_app_microservice"

  env_short                             = module.local.config.env_short
  resource_group_name                   = module.local.config.ca_resource_group_name
  container_app                         = module.local.config.container_app
  container_app_name                    = "selc-${module.local.config.env_short}-pnpg-onboarding-ms"
  container_app_environment_name        = module.local.config.container_app_environment_name
  image_name                            = "selfcare-onboarding-ms"
  image_tag                             = var.image_tag
  app_settings                          = local.app_settings_onboarding_ms
  secrets_names                         = local.onboarding_ms_secrets_names
  workload_profile_name                 = null
  key_vault_resource_group_name         = module.local.config.key_vault_resource_group_name
  key_vault_name                        = module.local.config.key_vault_name
  probes                                = module.local.config.quarkus_health_probes
  tags                                  = module.local.config.tags
  additional_user_assigned_identity_ids = [data.azurerm_user_assigned_identity.product_storage_blob_identity.id]
}
