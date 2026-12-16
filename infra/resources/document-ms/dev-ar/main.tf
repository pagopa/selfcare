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
  container_app_cpu              = 1.0
  container_app_memory           = "2Gi"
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

# PNPG tenant (SELC-9904): selcDocument lives on the PNPG Cosmos account, same as the legacy dev-pnpg stack naming
locals {
  pnpg_mongodb_rg_name               = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-cosmosdb-mongodb-rg"
  pnpg_cosmosdb_account_mongodb_name = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-cosmosdb-mongodb-account"
}

# No management locks on the PNPG Cosmos RG: the CD identity has "PagoPA Resource Lock Contributor"
# only on the AR Cosmos RG (infra/bootstrap/dev-ar/locals.tf), so locks/write would fail with 403.
# The cosmosdb_database module always creates a lock, hence the plain resource.
resource "azurerm_cosmosdb_mongo_database" "document_pnpg" {
  name                = "selcDocument"
  resource_group_name = local.pnpg_mongodb_rg_name
  account_name        = local.pnpg_cosmosdb_account_mongodb_name
}

module "collection_documents_pnpg" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "documents"
  resource_group_name         = local.pnpg_mongodb_rg_name
  cosmosdb_mongo_account_name = local.pnpg_cosmosdb_account_mongodb_name
  database_name               = azurerm_cosmosdb_mongo_database.document_pnpg.name

  lock_enable = false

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

# PNPG storage (interim, DEV only): the existing PNPG contracts storage, same binding as the AR
# onboarding Function. A dedicated PNPG documents storage (spec decision D2) is required before UAT.
# Storage Blob Data Contributor of this identity on it is granted by
# infra/core/_modules/user_managed_identity (invoked from infra/core/dev-pnpg/commons.tf).
data "azurerm_storage_account" "pnpg_contracts_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}pnpgcheckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "pnpg_documents_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-pnpg-documents-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-pnpg-user-managed-identity-rg"
}

# NOTE: Subnet, Private Endpoint and Private DNS zone group for the
# user-attachments storage account are managed by the storage_accounts module
# invoked from infra/core/<env>-ar/commons.tf
# (module.storage_user_attachments, app_name = "usrattach").
# Do NOT redeclare them here to avoid ownership conflicts / tag drift.

locals {
  pagopa_signature_source_ar    = "namirial"
  storage_container_contract_ar = "sc-d-documents-blob"
  storage_container_user_ar     = "sc-d-usrattach-blob"

  # tenant registry consumed by selfcare-sdk-tenant (SELC-9904). AR mirrors the canonical registry of
  # application.properties resolved with this stack's values; PNPG has no PagoPA signature (legacy behaviour).
  tenant_registry_document_ms = {
    AR = {
      mongo = {
        account                = "cosmos-ar"
        database               = "selcDocument"
        connectionStringEnvVar = "MONGODB_CONNECTION_STRING_AR"
      }
      jwt = {
        publicKeyEnvVar = "JWT_PUBLIC_KEY_AR"
        session = {
          audience = module.local.config.tenant_registry["AR"].jwt_audience
        }
      }
      signature = {
        source   = local.pagopa_signature_source_ar
        signer   = "PagoPA S.p.A."
        location = "Roma"
        reason   = "Firma contratto adesione prodotto"
        namirial = {
          baseUrlEnvVar  = "NAMIRIAL_BASE_URL_AR"
          userEnvVar     = "NAMIRIAL_SIGN_SERVICE_IDENTITY_USER_AR"
          passwordEnvVar = "NAMIRIAL_SIGN_SERVICE_IDENTITY_PASSWORD_AR"
        }
      }
      storages = {
        contracts = {
          account    = data.azurerm_storage_account.documents_storage.name
          container  = local.storage_container_contract_ar
          pathPrefix = ""
          authentication = {
            type                          = "MANAGED_IDENTITY"
            managedIdentityClientIdEnvVar = "AZURE_CLIENT_ID_AR_DOCUMENTS"
          }
        }
        user-attachments = {
          account    = data.azurerm_storage_account.user_attachments_storage.name
          container  = local.storage_container_user_ar
          pathPrefix = ""
          authentication = {
            type                          = "MANAGED_IDENTITY"
            managedIdentityClientIdEnvVar = "AZURE_CLIENT_ID_AR_DOCUMENTS"
          }
        }
      }
    }
    PNPG = {
      mongo = {
        account                = "cosmos-pnpg"
        database               = "selcDocument"
        connectionStringEnvVar = "MONGODB_CONNECTION_STRING_PNPG"
      }
      jwt = {
        publicKeyEnvVar = "JWT_PUBLIC_KEY_PNPG"
        session = {
          audience = module.local.config.tenant_registry["PNPG"].jwt_audience
        }
      }
      signature = {
        source = "disabled"
      }
      # interim: both keys on the PNPG contracts container, user attachments under their own prefix (D2 pending)
      storages = {
        contracts = {
          account    = data.azurerm_storage_account.pnpg_contracts_storage.name
          container  = "selc-${module.local.config.env_short}-contracts-blob"
          pathPrefix = ""
          authentication = {
            type                          = "MANAGED_IDENTITY"
            managedIdentityClientIdEnvVar = "AZURE_CLIENT_ID_PNPG_DOCUMENTS"
          }
        }
        user-attachments = {
          account    = data.azurerm_storage_account.pnpg_contracts_storage.name
          container  = "selc-${module.local.config.env_short}-contracts-blob"
          pathPrefix = "user-attachments"
          authentication = {
            type                          = "MANAGED_IDENTITY"
            managedIdentityClientIdEnvVar = "AZURE_CLIENT_ID_PNPG_DOCUMENTS"
          }
        }
      }
    }
  }

  app_settings_document_ms = [
    {
      name  = "SERVICE_TOKEN_ENFORCE"
      value = "true"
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
      value = "false"
    },
    {
      name  = "PAGOPA_SIGNATURE_SOURCE"
      value = local.pagopa_signature_source_ar
    },
    {
      name  = "STORAGE_CONTAINER_CONTRACT"
      value = local.storage_container_contract_ar
    },
    {
      name  = "STORAGE_CONTAINER_USER"
      value = local.storage_container_user_ar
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
      name  = "AZURE_CLIENT_ID_PNPG_DOCUMENTS"
      value = data.azurerm_user_assigned_identity.pnpg_documents_storage_blob_identity.client_id
    },
    {
      name  = "JWT_SESSION_AUDIENCE_AR"
      value = module.local.config.tenant_registry["AR"].jwt_audience
    },
    {
      name  = "TENANT_REGISTRY_JSON"
      value = jsonencode(local.tenant_registry_document_ms)
    },
    {
      name  = "TENANT_SUPPORTED_TENANTS"
      value = join(",", keys(local.tenant_registry_document_ms))
    },
    {
      name  = "SELFCARE_TENANT_STRICT_DATA_ISOLATION"
      value = tostring(module.local.config.strict_tenant_data_isolation)
    },
    # PNPG secrets read from the PNPG Key Vault by the CAE identity (access policy ar_cae_002 in infra/core/dev-pnpg)
    {
      name                = "MONGODB_CONNECTION_STRING_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/mongodb-connection-string"
    },
    {
      name                = "JWT_PUBLIC_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/jwt-public-key"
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

  additional_user_assigned_identity_ids = [
    data.azurerm_user_assigned_identity.document_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.pnpg_documents_storage_blob_identity.id
  ]
}

