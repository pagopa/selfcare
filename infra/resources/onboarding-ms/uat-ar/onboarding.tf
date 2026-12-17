###############################################################################
# GLOBAL VARIABLES
###############################################################################
module "local" {
  source = "../../_modules/local-env"

  env       = "uat"
  env_short = "u"
  domain    = "ar"

  dns_zone_prefix                = "uat.selfcare"
  api_dns_zone_prefix            = "api.uat.selfcare"
  private_dns_name_domain        = "mangopond-2a5d4d65.westeurope.azurecontainerapps.io"
  container_app_environment_name = "selc-u-cae-002"
  ca_resource_group_name         = "selc-u-container-app-002-rg"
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
    { keys = ["institution.id"], unique = false }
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
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}archeckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "cae_identity" {
  name                = "${module.local.config.container_app_environment_name}-managed_identity"
  resource_group_name = module.local.config.ca_resource_group_name
}

data "azurerm_user_assigned_identity" "product_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-product-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

# PNPG tenant served by this deployment: product storage and identity of the legacy PNPG stack
data "azurerm_storage_account" "pnpg_product_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}pnpgcheckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "pnpg_product_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-pnpg-product-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-pnpg-user-managed-identity-rg"
}

###############################################################################
# LOCAL VARIABLES
###############################################################################
locals {
  ar_key_vault_secrets_uri   = "https://${module.local.config.key_vault_name}.vault.azure.net/secrets"
  pnpg_key_vault_secrets_uri = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets"
  pnpg_private_dns_domain    = "thankfulsmoke-f977cdb9.westeurope.azurecontainerapps.io"

  app_settings_onboarding_ms = [
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics"
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "onboarding-ms"
    },
    {
      name  = "USER_REGISTRY_URL"
      value = "https://api.uat.pdv.pagopa.it/user-registry/v1"
    },
    {
      name  = "ONBOARDING_FUNCTIONS_URL"
      value = "https://selc-${module.local.config.env_short}-onboarding-fn.azurewebsites.net"
    },
    {
      name  = "STORAGE_CONTAINER_PRODUCT"
      value = "selc-${module.local.config.env_short}-product"
    },
    {
      name  = "MS_CORE_URL"
      value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_PARTY_REGISTRY_URL"
      value = "https://selc-${module.local.config.env_short}-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "SIGNATURE_VALIDATION_ENABLED"
      value = "false"
    },
    {
      name  = "MS_USER_URL"
      value = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_CORE_URL_AR"
      value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_CORE_URL_PNPG"
      value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_PARTY_REGISTRY_URL_AR"
      value = "https://selc-${module.local.config.env_short}-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_PARTY_REGISTRY_URL_PNPG"
      value = "https://selc-${module.local.config.env_short}-pnpg-party-reg-proxy-ca.${local.pnpg_private_dns_domain}"
    },
    {
      name  = "MS_USER_URL_AR"
      value = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_USER_URL_PNPG"
      value = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "PAGOPA_SIGNATURE_SOURCE"
      value = "namirial"
    },
    {
      name  = "NAMIRIAL_BASE_URL"
      value = "https://selc-${module.local.config.env_short}-namirial-sws-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "ONBOARDING-UPDATE-USER-REQUESTER"
      value = "true"
    },
    {
      name  = "ONBOARDING-REQUIRED-DOCUMENTS-ENABLED"
      value = "true"
    },
    {
      name  = "ONBOARDING_REQUIRED_DOCUMENTS_TENANTS"
      value = "AR"
    },
    {
      name  = "ONBOARDING_ALLOWED_INSTITUTIONS_PRODUCTS"
      value = "prod-pn-pg"
    },
    {
      name  = "MS_DOCUMENT_URL"
      value = "https://selc-${module.local.config.env_short}-document-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_PRODUCT_URL"
      value = "https://selc-${module.local.config.env_short}-product-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_DOCUMENT_URL_AR"
      value = "https://selc-${module.local.config.env_short}-document-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      # Required at startup with several tenants, but never called: PNPG has no document-ms
      # (same value as MS_DOCUMENT_URL_PNPG of the uat-ar onboarding-functions)
      name  = "MS_DOCUMENT_URL_PNPG"
      value = "https://selc-${module.local.config.env_short}-pnpg-document-ms-ca.${local.pnpg_private_dns_domain}"
    },
    {
      name  = "MS_PRODUCT_URL_AR"
      value = "https://selc-${module.local.config.env_short}-product-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_PRODUCT_URL_PNPG"
      value = "https://selc-${module.local.config.env_short}-product-ms-ca.${module.local.config.private_dns_name_domain}"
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
      name  = "AZURE_CLIENT_ID_PNPG_PRODUCT"
      value = data.azurerm_user_assigned_identity.pnpg_product_storage_blob_identity.client_id
    },
    {
      name  = "TENANT_SUPPORTED_TENANTS"
      value = "AR,PNPG"
    },
    {
      name  = "TENANT_REGISTRY_JSON"
      value = "{\"AR\": {\"mongo\": {\"account\": \"cosmos-ar\",\"database\": \"selcOnboarding\",\"connectionStringEnvVar\": \"MONGODB_CONNECTION_STRING_AR\"},\"jwt\": {\"publicKeyEnvVar\": \"JWT_PUBLIC_KEY_AR\"}, \"storages\":{\"products\":{\"account\":\"${data.azurerm_storage_account.product_storage.name}\",\"container\":\"selc-${module.local.config.env_short}-product\",\"pathPrefix\":\"\",\"authentication\":{\"type\":\"MANAGED_IDENTITY\",\"managedIdentityClientIdEnvVar\":\"AZURE_CLIENT_ID\"}}}}, \"PNPG\": {\"mongo\": {\"account\": \"cosmos-pnpg\",\"database\": \"selcOnboarding\",\"connectionStringEnvVar\": \"MONGODB_CONNECTION_STRING_PNPG\"},\"jwt\": {\"publicKeyEnvVar\": \"JWT_PUBLIC_KEY_PNPG\"}, \"storages\":{\"products\":{\"account\":\"${data.azurerm_storage_account.pnpg_product_storage.name}\",\"container\":\"selc-${module.local.config.env_short}-product\",\"pathPrefix\":\"\",\"authentication\":{\"type\":\"MANAGED_IDENTITY\",\"managedIdentityClientIdEnvVar\":\"AZURE_CLIENT_ID_PNPG_PRODUCT\"}}}}}"
    },
    # Per-tenant secrets as Key Vault references (container app secret = lower(name) with "-")
    {
      name                = "USER_REGISTRY_API_KEY_AR"
      key_vault_secret_id = "${local.ar_key_vault_secrets_uri}/user-registry-api-key"
    },
    {
      name                = "JWT_BEARER_TOKEN_AR"
      key_vault_secret_id = "${local.ar_key_vault_secrets_uri}/jwt-bearer-token-functions"
    },
    {
      name                = "MONGODB_CONNECTION_STRING_PNPG"
      key_vault_secret_id = "${local.pnpg_key_vault_secrets_uri}/mongodb-connection-string"
    },
    {
      name                = "JWT_PUBLIC_KEY_PNPG"
      key_vault_secret_id = "${local.pnpg_key_vault_secrets_uri}/jwt-public-key"
    },
    {
      name                = "USER_REGISTRY_API_KEY_PNPG"
      key_vault_secret_id = "${local.pnpg_key_vault_secrets_uri}/user-registry-api-key"
    },
    {
      name                = "JWT_BEARER_TOKEN_PNPG"
      key_vault_secret_id = "${local.pnpg_key_vault_secrets_uri}/jwt-bearer-token-functions"
    }
  ]

  onboarding_ms_secrets_names = {
    "JWT_PUBLIC_KEY_AR"                       = "jwt-public-key"
    "JWT_BEARER_TOKEN"                        = "jwt-bearer-token-functions"
    "MONGODB_CONNECTION_STRING_AR"            = "mongodb-connection-string"
    "USER-REGISTRY-API-KEY"                   = "user-registry-api-key"
    "ONBOARDING-FUNCTIONS-API-KEY"            = "fn-onboarding-primary-key"
    "APPLICATIONINSIGHTS_CONNECTION_STRING"   = "appinsights-connection-string"
    "NAMIRIAL_SIGN_SERVICE_IDENTITY_USER"     = "namirial-sign-service-user"
    "NAMIRIAL_SIGN_SERVICE_IDENTITY_PASSWORD" = "namirial-sign-service-psw"
  }
}

module "container_app_onboarding_ms" {
  source = "../../_modules/container_app_microservice"

  env_short                             = module.local.config.env_short
  resource_group_name                   = module.local.config.ca_resource_group_name
  container_app                         = module.local.config.container_app
  container_app_name                    = "selc-${module.local.config.env_short}-onboarding-ms"
  container_app_environment_name        = module.local.config.container_app_environment_name
  image_name                            = "selfcare-onboarding-ms"
  image_tag                             = var.image_tag
  app_settings                          = local.app_settings_onboarding_ms
  secrets_names                         = local.onboarding_ms_secrets_names
  key_vault_resource_group_name         = module.local.config.key_vault_resource_group_name
  key_vault_name                        = module.local.config.key_vault_name
  probes                                = module.local.config.quarkus_health_probes
  tags                                  = module.local.config.tags
  additional_user_assigned_identity_ids = [data.azurerm_user_assigned_identity.product_storage_blob_identity.id, data.azurerm_user_assigned_identity.pnpg_product_storage_blob_identity.id]
}
