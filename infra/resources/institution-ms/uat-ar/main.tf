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
  container_app_max_replicas     = 5
}

###############################################################################
# DATA SOURCES
###############################################################################
data "azurerm_storage_account" "product_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}archeckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-checkout-fe-rg"
}

data "azurerm_storage_account" "pnpg_product_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}pnpgcheckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "pnpg_product_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-pnpg-product-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-pnpg-user-managed-identity-rg"
}

data "azurerm_user_assigned_identity" "product_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-product-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

data "azurerm_storage_account" "documents_storage" {
  name                = "sc${module.local.config.env_short}${module.local.config.location_short}ardocumentsst01"
  resource_group_name = "selc-${module.local.config.env_short}-documents-storage-rg"
}

data "azurerm_user_assigned_identity" "documents_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-documents-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

data "azurerm_user_assigned_identity" "delegations_eventhub_sender_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-sc-delegations-eventhub-sender-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

###############################################################################
# COSMOS DB
###############################################################################

module "cosmosdb" {
  source = "../../_modules/cosmosdb_database"

  database_name               = "selcMsCore"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
}

module "collection_institution" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "Institution"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true },
    { keys = ["externalId"], unique = true },
    { keys = ["geographicTaxonomies.code"], unique = false },
    { keys = ["onboarding.productId"], unique = false },
    { keys = ["taxCode"], unique = false }
  ]
}

module "collection_delegations" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "Delegations"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true },
    { keys = ["institutionFromName"], unique = false },
    { keys = ["from"], unique = false },
    { keys = ["to"], unique = false },
    { keys = ["toTaxCode"], unique = false },
    { keys = ["fromTaxCode"], unique = false },
    { keys = ["to", "status", "type", "productId", "createdAt"], unique = false },
    { keys = ["from", "status", "type", "productId", "createdAt"], unique = false },
    { keys = ["createdAt"], unique = false },
    { keys = ["updatedAt"], unique = false }
  ]
}

module "collection_mail_notification" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "MailNotification"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true },
    { keys = ["moduleDayOfTheEpoch"], unique = false },
    { keys = ["institutionId"], unique = true }
  ]
}

module "collection_institution_counters" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "InstitutionCounters"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
  database_name               = module.cosmosdb.database_name

  lock_enable = true

  indexes = [
    { keys = ["_id"], unique = true }
  ]
}

###############################################################################
# Institution MS
###############################################################################
locals {
  image_tag = var.image_tag

  app_settings_institution_ms = [
    {
      name  = "SERVICE_TOKEN_ENFORCE"
      value = "true"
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
      name  = "TENANT_MONGODB_ENABLED"
      value = "true"
    },
    {
      name  = "TENANT_STORAGE_ENABLED"
      value = "true"
    },
    {
      name  = "TENANT_STORAGE_MANDATORY_KEYS"
      value = "products,mail-templates"
    },
    {
      name  = "TENANT_STRICT_DATA_ISOLATION"
      value = "true"
    },
    {
      name = "SELFCARE_TENANT_DATA_ISOLATION"
      value = jsonencode({
        AR = {
          mongo = {
            account                = "cosmos-ar"
            database               = module.cosmosdb.database_name
            connectionStringEnvVar = "MONGODB_CONNECTION_STRING_AR"
          }
          jwt = {
            publicKeyEnvVar = "JWT_PUBLIC_KEY_AR"
            session         = { audience = module.local.config.tenant_registry["AR"].jwt_audience }
          }
          userRegistry = {
            apiKeyEnvVar = "USER_REGISTRY_API_KEY_AR"
          }
          oneMail = {
            url          = "https://uat.onemail.pagopa.it"
            sender       = "noreply@selfcare.pagopa.it"
            apiKeyEnvVar = "ONE_MAIL_API_KEY_AR"
          }
          pec = {
            host           = "smtps.pec.aruba.it"
            port           = 465
            sender         = "noreply@areariservata.pagopa.it"
            usernameEnvVar = "SMTP_USR_AR"
            passwordEnvVar = "SMTP_PSW_AR"
          }
          eventHub = {
            namespaceUrl = "https://selc-u-eventhub-ns.servicebus.windows.net/"
            topic        = "sc-delegations"
            authentication = {
              type                          = "MANAGED_IDENTITY"
              managedIdentityClientIdEnvVar = "EVENTHUB_SENDER_MANAGED_IDENTITY_CLIENT_ID"
            }
          }
          storages = {
            products = {
              account   = data.azurerm_storage_account.product_storage.name
              container = "selc-u-product"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "INSTITUTION_PRODUCTS_STORAGE_CLIENT_ID"
              }
            }
            mail-templates = {
              account   = "scuweuardocumentsst01"
              container = "sc-u-documents-blob"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "INSTITUTION_MAIL_TEMPLATES_STORAGE_CLIENT_ID"
              }
            }
          }
        }
        # PNPG tenant: values copied from the dedicated uat-pnpg deploy
        PNPG = {
          mongo = {
            account                = "cosmos-pnpg"
            database               = module.cosmosdb.database_name
            connectionStringEnvVar = "MONGODB_CONNECTION_STRING_PNPG"
          }
          jwt = {
            publicKeyEnvVar = "JWT_PUBLIC_KEY_PNPG"
            session         = { audience = module.local.config.tenant_registry["PNPG"].jwt_audience }
          }
          userRegistry = {
            apiKeyEnvVar = "USER_REGISTRY_API_KEY_PNPG"
          }
          oneMail = {
            url          = "https://uat.onemail.pagopa.it"
            sender       = "noreply@selfcare.pagopa.it"
            apiKeyEnvVar = "ONE_MAIL_API_KEY_PNPG"
          }
          pec = {
            host           = "smtps.pec.aruba.it"
            port           = 465
            sender         = "noreply@areariservata.pagopa.it"
            usernameEnvVar = "SMTP_USR_PNPG"
            passwordEnvVar = "SMTP_PSW_PNPG"
          }
          storages = {
            products = {
              account   = data.azurerm_storage_account.pnpg_product_storage.name
              container = "selc-u-product"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "INSTITUTION_PRODUCTS_STORAGE_CLIENT_ID_PNPG"
              }
            }
            mail-templates = {
              account   = data.azurerm_storage_account.pnpg_product_storage.name
              container = "$web"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "INSTITUTION_MAIL_TEMPLATES_STORAGE_CLIENT_ID_PNPG"
              }
            }
          }
        }
      })
    },
    {
      name  = "DESTINATION_MAILS"
      value = "pectest@pec.pagopa.it"
    },
    {
      name  = "SELFCARE_URL"
      value = "https://selfcare.pagopa.it"
    },
    {
      name  = "LOGO_URL"
      value = "https://uat.selfcare.pagopa.it/institutions/"
    },
    {
      name  = "MAIL_TEMPLATE_DELEGATION_NOTIFICATION_PATH"
      value = "contracts/template/mail/delegation-notification/1.0.1.json"
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "institution-ms"
    },
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics"
    },
    {
      name  = "APPLICATIONINSIGHTS_INSTRUMENTATION_LOGGING_LEVEL"
      value = "OFF"
    },
    {
      name  = "EXTERNAL_API_LOG_LEVEL"
      value = "DEBUG"
    },
    {
      name  = "SMTP_SSL"
      value = "true"
    },
    {
      name  = "MS_NOTIFICATION_MANAGER_URL"
      value = "https://selc-${module.local.config.env_short}-notification-mngr-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_PARTY_REGISTRY_PROXY_URL"
      value = "https://selc-${module.local.config.env_short}-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_USER_REGISTRY_URL"
      value = "https://api.uat.pdv.pagopa.it/user-registry/v1"
    },
    {
      name  = "SELFCARE_USER_URL"
      value = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "PEC_NOTIFICATION_DISABLED"
      value = "false"
    },
    {
      name  = "INSTITUTION_MAIL_TEMPLATES_STORAGE_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.documents_storage_blob_identity.client_id
    },
    {
      name  = "INSTITUTION_PRODUCTS_STORAGE_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.product_storage_blob_identity.client_id
    },
    {
      name  = "EVENTHUB_SENDER_MANAGED_IDENTITY_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.delegations_eventhub_sender_identity.client_id
    },
    {
      name  = "USER_MAIL_ENABLED"
      value = "false"
    },
    {
      name  = "INSTITUTION_ID_SEQ_TENANTS"
      value = "AR"
    },
    # PNPG tenant: per-tenant overrides and storage identities
    {
      name  = "PEC_NOTIFICATION_DISABLED_TENANTS"
      value = "PNPG"
    },
    {
      name  = "LOGO_URL_PNPG"
      value = "https://pnpg.uat.selfcare.pagopa.it/institutions/"
    },
    {
      name  = "INSTITUTION_PRODUCTS_STORAGE_CLIENT_ID_PNPG"
      value = data.azurerm_user_assigned_identity.pnpg_product_storage_blob_identity.client_id
    },
    {
      name  = "INSTITUTION_MAIL_TEMPLATES_STORAGE_CLIENT_ID_PNPG"
      value = data.azurerm_user_assigned_identity.pnpg_product_storage_blob_identity.client_id
    },
    # PNPG secrets read from the PNPG Key Vault
    {
      name                = "MONGODB_CONNECTION_STRING_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/mongodb-connection-string"
    },
    {
      name                = "JWT_PUBLIC_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/jwt-public-key"
    },
    {
      name                = "USER_REGISTRY_API_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/user-registry-api-key"
    },
    {
      name                = "ONE_MAIL_API_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/onemail-api-key"
    },
    {
      name                = "SMTP_USR_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/smtp-usr"
    },
    {
      name                = "SMTP_PSW_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/smtp-psw"
    }
  ]

  secrets_names_institution_ms = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING"    = "appinsights-connection-string"
    "MONGODB_CONNECTION_STRING_AR"             = "mongodb-connection-string"
    "SMTP_USR_AR"                              = "smtp-usr"
    "SMTP_PSW_AR"                              = "smtp-psw"
    "ONBOARDING_INSTITUTION_ALTERNATIVE_EMAIL" = "party-test-institution-email"
    "USER_REGISTRY_API_KEY_AR"                 = "user-registry-api-key"
    "JWT_PUBLIC_KEY_AR"                        = "jwt-public-key"
    "ONE_MAIL_API_KEY_AR"                      = "onemail-api-key"
  }
}

module "container_app_institution_ms" {
  source = "../../_modules/container_app_microservice"

  env_short           = module.local.config.env_short
  resource_group_name = module.local.config.ca_resource_group_name
  container_app = merge(module.local.config.container_app, {
    scale_rules = concat(module.local.config.container_app.scale_rules, [
      {
        name = "http-scale-rule"
        custom = {
          type = "http"
          metadata = {
            concurrentRequests = "30"
          }
        }
      }
    ])
  })
  container_app_name             = "selc-${module.local.config.env_short}-institution-ms"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-institution-ms"
  image_tag                      = var.image_tag
  probes                         = module.local.config.spring_health_probes
  app_settings                   = local.app_settings_institution_ms
  secrets_names                  = local.secrets_names_institution_ms
  key_vault_resource_group_name  = module.local.config.key_vault_resource_group_name
  key_vault_name                 = module.local.config.key_vault_name
  tags                           = module.local.config.tags
  additional_user_assigned_identity_ids = [
    data.azurerm_user_assigned_identity.product_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.pnpg_product_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.documents_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.delegations_eventhub_sender_identity.id
  ]
}
