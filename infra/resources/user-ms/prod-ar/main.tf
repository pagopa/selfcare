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
# DATA SOURCES
###############################################################################

data "azurerm_storage_account" "product_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}${module.local.config.domain}checkoutst01"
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

data "azurerm_user_assigned_identity" "users_eventhub_sender_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-sc-users-eventhub-sender-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

data "azurerm_user_assigned_identity" "fd_eventhub_sender_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-selfcare-fd-eventhub-sender-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

data "azurerm_user_assigned_identity" "internal_events_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-internal-events-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-internal-events-rg"
}

###############################################################################
# COSMOS DB
###############################################################################

module "cosmosdb" {
  source = "../../_modules/cosmosdb_database"

  database_name               = "selcUser"
  resource_group_name         = module.local.config.mongo_db.mongodb_rg_name
  cosmosdb_mongo_account_name = module.local.config.mongo_db.cosmosdb_account_mongodb_name
}

module "collection_user_institutions" {
  source = "../../_modules/cosmosdb_collection"

  name                        = "userInstitutions"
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
      keys   = ["userId", "institutionId"]
      unique = false
    }
  ]
}

###############################################################################
# Container App
###############################################################################

locals {
  tenant_id = "AR"
  tenant_registry = {
    (local.tenant_id) = {
      mongo = {
        account                = module.local.config.mongo_db.cosmosdb_account_mongodb_name
        database               = module.cosmosdb.database_name
        connectionStringEnvVar = "MONGODB_CONNECTION_STRING_AR"
      }
      jwt          = { publicKeyEnvVar = "JWT_PUBLIC_KEY_AR", session = { audience = module.local.config.tenant_registry["AR"].jwt_audience } }
      userRegistry = { apiKeyEnvVar = "USER_REGISTRY_API_KEY_AR" }
      storages = {
        products = {
          account   = data.azurerm_storage_account.product_storage.name
          container = "selc-${module.local.config.env_short}-product"
          authentication = {
            type                          = "MANAGED_IDENTITY"
            managedIdentityClientIdEnvVar = "PRODUCTS_STORAGE_MANAGED_IDENTITY_CLIENT_ID_AR"
          }
        }
      }
    }
    PNPG = {
      mongo = {
        account                = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-cosmosdb-mongodb-account"
        database               = "selcUser"
        connectionStringEnvVar = "MONGODB_CONNECTION_STRING_PNPG"
      }
      jwt          = { publicKeyEnvVar = "JWT_PUBLIC_KEY_PNPG", session = { audience = module.local.config.tenant_registry["PNPG"].jwt_audience } }
      userRegistry = { apiKeyEnvVar = "USER_REGISTRY_API_KEY_PNPG" }
      storages = {
        products = {
          account   = data.azurerm_storage_account.pnpg_product_storage.name
          container = "selc-${module.local.config.env_short}-product"
          authentication = {
            type                          = "MANAGED_IDENTITY"
            managedIdentityClientIdEnvVar = "PRODUCTS_STORAGE_MANAGED_IDENTITY_CLIENT_ID_PNPG"
          }
        }
      }
    }
  }
  app_settings_user_ms = [
    {
      name  = "SERVICE_TOKEN_ENFORCE"
      value = "false"
    },
    { name = "TENANT_SUPPORTED_TENANTS", value = "AR,PNPG" },
    { name = "TENANT_ENFORCEMENT_ENABLED", value = "true" },
    { name = "TENANT_REGISTRY_JSON", value = jsonencode(local.tenant_registry) },
    { name = "SELFCARE_TENANT_STRICT_DATA_ISOLATION", value = "true" }, # selcUser.userInstitutions fully tagged; independent of the shared flag
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics",
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "user-ms",
    },
    {
      name  = "EVENT_HUB_BASE_PATH"
      value = "https://selc-p-eventhub-ns.servicebus.windows.net/"
    },
    {
      name  = "EVENT_HUB_SC_USERS_TOPIC"
      value = "sc-users"
    },
    {
      name  = "EVENT_HUB_SELFCARE_FD_TOPIC"
      value = "selfcare-fd"
    },
    {
      name  = "SHARED_ACCESS_KEY_NAME"
      value = "selfcare-wo"
    },
    {
      name  = "FD_SHARED_ACCESS_KEY_NAME"
      value = "external-interceptor-wo"
    },
    {
      name  = "TENANT_AR_EVENTHUB_USERS_ENABLED"
      value = true
    },
    {
      name  = "USER_REGISTRY_URL"
      value = "https://api.pdv.pagopa.it/user-registry/v1"
    },
    {
      name  = "USER_MS_RETRY_MIN_BACKOFF"
      value = 5
    },
    {
      name  = "USER_MS_RETRY_MAX_BACKOFF"
      value = 60
    },
    {
      name  = "USER_MS_RETRY"
      value = 3
    },
    {
      name  = "TENANT_AR_SELFCARE_URL"
      value = "https://selfcare.pagopa.it"
    },
    {
      name  = "ONBOARDING_URL"
      value = "https://selc-${module.local.config.env_short}-onboarding-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USER_GROUP_URL"
      value = "https://selc-${module.local.config.env_short}-user-group-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "WEBHOOK_URL"
      value = "https://selc-${module.local.config.env_short}-webhook-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "TENANT_AR_WEBHOOK_ENABLED"
      value = true
    },
    {
      name  = "PRODUCTS_STORAGE_MANAGED_IDENTITY_CLIENT_ID_AR"
      value = data.azurerm_user_assigned_identity.product_storage_blob_identity.client_id
    },
    {
      name  = "EVENTHUB_SENDER_MANAGED_IDENTITY_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.users_eventhub_sender_identity.client_id
    },
    {
      name  = "EVENTHUBFD_SENDER_MANAGED_IDENTITY_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.fd_eventhub_sender_identity.client_id
    },
    {
      name  = "TENANT_AR_INTERNALEVENTS_ENABLED"
      value = "true"
    },
    {
      name  = "TENANT_AR_INTERNALEVENTS_NAMESPACE"
      value = "selc-${module.local.config.env_short}-${module.local.config.domain}-internal-events.servicebus.windows.net"
    },
    {
      name  = "TENANT_AR_INTERNALEVENTS_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.internal_events_identity.client_id
    },
    {
      name  = "TENANT_AR_ACTIVATE_TEMPLATE_ID"
      value = "selfcare_user-activated_v1"
    },
    {
      name  = "TENANT_AR_DELETE_TEMPLATE_ID"
      value = "selfcare_user-deleted_v1"
    },
    {
      name  = "TENANT_AR_SUSPEND_TEMPLATE_ID"
      value = "selfcare_user-suspended_v1"
    },
    {
      name  = "TENANT_AR_REQUEST_TEMPLATE_ID"
      value = "selfcare_user-request_v1"
    },
    {
      name  = "TENANT_AR_CONVENTION_TEMPLATE_ID"
      value = "selfcare_convention-request_v1"
    },
    {
      name  = "TENANT_AR_CREATE_MULTI_ROLE_TEMPLATE_ID"
      value = "selfcare_user-added-multi-role_v1"
    },
    {
      name  = "TENANT_AR_CREATE_SINGLE_ROLE_TEMPLATE_ID"
      value = "selfcare_user-added-single-role_v1"
    },
    {
      name  = "ONE_MAIL_URL"
      value = "https://onemail.pagopa.it"
    },
    {
      name  = "TENANT_AR_MAIL_ENABLED"
      value = true
    },
    {
      name  = "TENANT_AR_MAIL_SENDER",
      value = "noreply@areariservata.pagopa.it"
    },
    # PNPG tenant: values copied from the dedicated prod-pnpg deploy
    {
      name  = "PRODUCTS_STORAGE_MANAGED_IDENTITY_CLIENT_ID_PNPG"
      value = data.azurerm_user_assigned_identity.pnpg_product_storage_blob_identity.client_id
    },
    {
      name  = "TENANT_PNPG_SELFCARE_URL"
      value = "https://imprese.notifichedigitali.it"
    },
    {
      name  = "TENANT_PNPG_WEBHOOK_ENABLED"
      value = false
    },
    {
      name  = "TENANT_PNPG_ACTIVATE_TEMPLATE_ID"
      value = "selfcare_pnpg-user-activated_v1"
    },
    {
      name  = "TENANT_PNPG_DELETE_TEMPLATE_ID"
      value = "selfcare_pnpg-user-deleted_v1"
    },
    {
      name  = "TENANT_PNPG_SUSPEND_TEMPLATE_ID"
      value = "selfcare_pnpg-user-suspended_v1"
    },
    {
      name  = "TENANT_PNPG_CREATE_SINGLE_ROLE_TEMPLATE_ID"
      value = "selfcare_pnpg-user-added-single-role_v1"
    },
    {
      name  = "TENANT_PNPG_MAIL_ENABLED"
      value = true
    },
    {
      name  = "TENANT_PNPG_MAIL_SENDER"
      value = "noreply@areariservata.pagopa.it"
    },
    # PNPG secrets read from the PNPG Key Vault
    {
      name                = "JWT_PUBLIC_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/jwt-public-key"
    },
    {
      name                = "MONGODB_CONNECTION_STRING_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/mongodb-connection-string"
    },
    {
      name                = "USER_REGISTRY_API_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/user-registry-api-key"
    },
    {
      name                = "TENANT_PNPG_ONE_MAIL_API_KEY"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/onemail-api-key-prod"
    }
  ]

  secrets_names_user_ms = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
    "JWT_PUBLIC_KEY_AR"                     = "jwt-public-key"
    "MONGODB_CONNECTION_STRING_AR"          = "mongodb-connection-string"
    "USER_REGISTRY_API_KEY_AR"              = "user-registry-api-key"
    "AWS-SES-ACCESS-KEY-ID"                 = "aws-ses-access-key-id"
    "AWS-SES-SECRET-ACCESS-KEY"             = "aws-ses-secret-access-key"
    "TENANT_AR_ONE_MAIL_API_KEY"            = "onemail-api-key-prod"
  }
}

module "container_app_user_ms" {
  source = "../../_modules/container_app_microservice"

  env_short                      = module.local.config.env_short
  resource_group_name            = module.local.config.ca_resource_group_name
  container_app                  = module.local.config.container_app
  container_app_name             = "${module.local.config.project}-user-ms"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-user-ms"
  image_tag                      = var.image_tag
  app_settings                   = local.app_settings_user_ms
  secrets_names                  = local.secrets_names_user_ms
  key_vault_resource_group_name  = module.local.config.key_vault_resource_group_name
  key_vault_name                 = module.local.config.key_vault_name
  probes                         = module.local.config.quarkus_health_probes
  tags                           = module.local.config.tags
  additional_user_assigned_identity_ids = [
    data.azurerm_user_assigned_identity.product_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.pnpg_product_storage_blob_identity.id,
    data.azurerm_user_assigned_identity.users_eventhub_sender_identity.id,
    data.azurerm_user_assigned_identity.fd_eventhub_sender_identity.id,
    data.azurerm_user_assigned_identity.internal_events_identity.id
  ]
}
