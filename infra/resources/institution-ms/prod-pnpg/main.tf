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
  container_app_min_replicas     = 3
  container_app_max_replicas     = 10
  container_app_desired_replicas = "3"
  container_app_cpu              = 1.25
  container_app_memory           = "2.5Gi"
}

###############################################################################
# DATA SOURCES
###############################################################################
data "azurerm_storage_account" "product_storage" {
  name                = "selc${module.local.config.env_short}${module.local.config.location_short}pnpgcheckoutst01"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.location_short}-pnpg-checkout-fe-rg"
}

data "azurerm_user_assigned_identity" "product_storage_blob_identity" {
  name                = "selc-${module.local.config.env_short}-${module.local.config.domain}-product-storage-blob-managed-identity"
  resource_group_name = "selc-${module.local.config.env_short}-${module.local.config.domain}-user-managed-identity-rg"
}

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
# Institution MS (PNPG)
###############################################################################
locals {
  image_tag = var.image_tag

  app_settings_institution_ms = [
    {
      name  = "SERVICE_TOKEN_ENFORCE"
      value = "false"
    },
    {
      name  = "TENANT_SUPPORTED_TENANTS"
      value = "PNPG"
    },
    {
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
            url          = "https://onemail.pagopa.it"
            sender       = "noreply@areariservata.pagopa.it"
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
              account   = data.azurerm_storage_account.product_storage.name
              container = "selc-p-product"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "INSTITUTION_PRODUCTS_STORAGE_CLIENT_ID"
              }
            }
            mail-templates = {
              account   = "selcpweupnpgcheckoutst01"
              container = "$web"
              authentication = {
                type                          = "MANAGED_IDENTITY"
                managedIdentityClientIdEnvVar = "INSTITUTION_MAIL_TEMPLATES_STORAGE_CLIENT_ID"
              }
            }
          }
        }
      })
    },
    {
      name  = "SELFCARE_URL"
      value = "https://selfcare.pagopa.it"
    },
    {
      name  = "LOGO_URL"
      value = "https://pnpg.selfcare.pagopa.it/institutions/"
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
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics -XX:MaxRAMPercentage=70 -Djava.net.preferIPv4Stack=true -Dnetworkaddress.cache.ttl=30 -Dnetworkaddress.cache.negative.ttl=1"
    },
    {
      name  = "APPLICATIONINSIGHTS_INSTRUMENTATION_LOGGING_LEVEL"
      value = "OFF"
    },
    {
      name  = "APP_LOG_LEVEL"
      value = "INFO"
    },
    {
      name  = "MONGO_TEMPLATE_LOG_LEVEL"
      value = "INFO"
    },
    {
      name  = "SMTP_SSL"
      value = "true"
    },
    {
      name  = "MS_NOTIFICATION_MANAGER_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-notification-mngr-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_PARTY_REGISTRY_PROXY_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_USER_REGISTRY_URL"
      value = "https://api.pdv.pagopa.it/user-registry/v1"
    },
    {
      name  = "SELFCARE_USER_URL"
      value = "https://selc-${module.local.config.env_short}-pnpg-user-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "PEC_NOTIFICATION_DISABLED"
      value = "true"
    },
    {
      name  = "INSTITUTION_MAIL_TEMPLATES_STORAGE_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.product_storage_blob_identity.client_id
    },
    {
      name  = "INSTITUTION_PRODUCTS_STORAGE_CLIENT_ID"
      value = data.azurerm_user_assigned_identity.product_storage_blob_identity.client_id
    },
    {
      name  = "USER_MAIL_ENABLED"
      value = "false"
    },
    {
      name  = "INSTITUTION_ID_SEQ_TENANTS"
      value = ""
    }
  ]

  secrets_names_institution_ms = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING"    = "appinsights-connection-string"
    "MONGODB_CONNECTION_STRING_PNPG"           = "mongodb-connection-string"
    "SMTP_USR_PNPG"                            = "smtp-usr"
    "SMTP_PSW_PNPG"                            = "smtp-psw"
    "ONBOARDING_INSTITUTION_ALTERNATIVE_EMAIL" = "party-test-institution-email"
    "USER_REGISTRY_API_KEY_PNPG"               = "user-registry-api-key"
    "JWT_PUBLIC_KEY_PNPG"                      = "jwt-public-key"
    "ONE_MAIL_API_KEY_PNPG"                    = "onemail-api-key"
  }
}

module "container_app_institution_ms_pnpg" {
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
  container_app_name             = "selc-${module.local.config.env_short}-pnpg-institution-ms"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-institution-ms"
  image_tag                      = var.image_tag
  probes                         = module.local.config.spring_health_probes
  app_settings                   = local.app_settings_institution_ms
  secrets_names                  = local.secrets_names_institution_ms
  workload_profile_name          = null
  key_vault_resource_group_name  = module.local.config.key_vault_resource_group_name
  key_vault_name                 = module.local.config.key_vault_name
  tags                           = module.local.config.tags
  additional_user_assigned_identity_ids = [
    data.azurerm_user_assigned_identity.product_storage_blob_identity.id
  ]
}
