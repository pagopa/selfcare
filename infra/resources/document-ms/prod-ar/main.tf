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
  container_app_cpu              = 2.0
  container_app_memory           = "4Gi"
}

###############################################################################
# CosmosDB
###############################################################################

module "cosmosdb_document" {
  source = "../../_modules/cosmosdb_database"

  database_name               = "selcDocument"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
}

module "collection_documents" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "documents"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = "selcDocument"

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true },
    { keys = ["onboardingId"], unique = false },
    { keys = ["rootOnboardingId"], unique = false },
    { keys = ["productId"], unique = false },
    { keys = ["type"], unique = false },
    { keys = ["attachmentName"], unique = false },
    { keys = ["createdAt"], unique = false },
    { keys = ["rootOnboardingId", "type", "createdAt"], unique = false }
  ]
}

###############################################################################
# Container App
###############################################################################

###############################################################################
# DATA SOURCES
###############################################################################
data "azurerm_storage_account" "documents_storage" {
  name                = "sc${module.local.config.env_short}${module.local.config.location_short}ardocumentsst01"
  resource_group_name = "selc-${module.local.config.env_short}-documents-storage-rg"
}

data "azurerm_storage_account" "user_attachments_storage" {
  name                = "sc${module.local.config.env_short}${module.local.config.location_short}arusrattachst01"
  resource_group_name = "selc-${module.local.config.env_short}-user-attachments-storage-rg"
}

data "azurerm_user_assigned_identity" "document_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-documents-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

resource "azurerm_role_assignment" "document_user_attachments_blob_identity_role_assignment" {
  scope                = data.azurerm_storage_account.user_attachments_storage.id
  role_definition_name = "Storage Blob Data Contributor"
  principal_id         = data.azurerm_user_assigned_identity.document_storage_blob_identity.principal_id
}

# NOTE: Subnet, Private Endpoint and Private DNS zone group for the
# user-attachments storage account are managed by the storage_accounts module
# invoked from infra/core/<env>-ar/commons.tf
# (module.storage_user_attachments, app_name = "usrattach").
# Do NOT redeclare them here to avoid ownership conflicts / tag drift.

locals {
  app_settings_document_ms = [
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
      value = "document-ms"
    },
    {
      name  = "SIGNATURE_VALIDATION_ENABLED"
      value = "true"
    },
    {
      name  = "PAGOPA_SIGNATURE_SOURCE"
      value = "namirial"
    },
    {
      name  = "STORAGE_CONTAINER_CONTRACT"
      value = "sc-p-documents-blob"
    },
    {
      name  = "STORAGE_CONTAINER_USER"
      value = "sc-p-usrattach-blob"
    },
    {
      name  = "NAMIRIAL_BASE_URL"
      value = "https://selc-${module.local.config.env_short}-namirial-sws-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "NAMIRIAL_BASE_URL_AR"
      value = "https://selc-${module.local.config.env_short}-namirial-sws-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "DOCUMENT_MS_UPLOAD_MAX_BODY_SIZE"
      value = "10M"
    },
    {
      name  = "AZURE_STORAGE_ACCOUNT_NAME_CONTRACTS"
      value = data.azurerm_storage_account.documents_storage.name
    },
    {
      name  = "AZURE_STORAGE_ACCOUNT_NAME_USER"
      value = data.azurerm_storage_account.user_attachments_storage.name
    },
    {
      name  = "AZURE_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.document_storage_blob_identity.client_id
    },
    {
      name  = "AZURE_CLIENT_ID_AR_DOCUMENTS"
      value = data.azurerm_user_assigned_identity.document_storage_blob_identity.client_id
    },
    {
      name  = "JWT_SESSION_AUDIENCE_AR"
      value = module.local.config.tenant_registry["AR"].jwt_audience
    },
    {
      name  = "TENANT_SUPPORTED_TENANTS"
      value = "AR"
    },
    {
      name  = "SELFCARE_TENANT_STRICT_DATA_ISOLATION"
      value = tostring(module.local.config.strict_tenant_data_isolation)
    }
  ]

  secrets_names_document_ms = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
    "JWT_PUBLIC_KEY"                        = "jwt-public-key"
    # Legacy names, still read by the image currently deployed. Remove them once the
    # tenant-aware image is rolled out (SELC-DMS-07.02).
    "MONGODB_CONNECTION_STRING"               = "mongodb-connection-string"
    "NAMIRIAL_SIGN_SERVICE_IDENTITY_USER"     = "namirial-sign-service-user"
    "NAMIRIAL_SIGN_SERVICE_IDENTITY_PASSWORD" = "namirial-sign-service-psw"
    # Tenant-bound references used by tenant.registry.json (Multitenant Step 2)
    "MONGODB_CONNECTION_STRING_AR"               = "mongodb-connection-string"
    "JWT_PUBLIC_KEY_AR"                          = "jwt-public-key"
    "NAMIRIAL_SIGN_SERVICE_IDENTITY_USER_AR"     = "namirial-sign-service-user"
    "NAMIRIAL_SIGN_SERVICE_IDENTITY_PASSWORD_AR" = "namirial-sign-service-psw"
  }
}

module "container_app_document_ms" {
  source = "../../_modules/container_app_microservice"

  env_short                      = module.local.config.env_short
  resource_group_name            = module.local.config.ca_resource_group_name
  container_app                  = module.local.config.container_app
  container_app_name             = "${module.local.config.project}-document-ms"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-document-ms"
  image_tag                      = var.image_tag
  app_settings                   = local.app_settings_document_ms
  secrets_names                  = local.secrets_names_document_ms

  key_vault_resource_group_name = module.local.config.key_vault_resource_group_name
  key_vault_name                = module.local.config.key_vault_name

  probes = module.local.config.quarkus_health_probes

  tags = module.local.config.tags

  additional_user_assigned_identity_ids = [data.azurerm_user_assigned_identity.document_storage_blob_identity.id]
}
