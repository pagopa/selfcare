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

locals {
  ca_base_name = "selc-${module.local.config.env_short}-ext-api-backend"
  ca_name      = "${local.ca_base_name}-ca"
  # storage_logs    = "selc${module.local.config.env_short}stlogs"
  # storage_logs_rg = "selc-${module.local.config.env_short}-logs-storage-rg"

  # pnpg_suffix = var.is_pnpg == true ? "-pnpg" : ""
  # project     = "selc-${var.env_short}"
  # env_url     = var.env_short == "p" ? "" : ".${var.env}"
  # env         = var.env

  # container_app_environment_name = "${local.project}${local.pnpg_suffix}-${var.cae_name}"
  # ca_resource_group_name         = "${local.project}-container-app${var.suffix_increment}-rg"
  monitor_rg_name          = "${module.local.config.prefix}-${module.local.config.env_short}-monitor-rg"
  monitor_appinsights_name = "${module.local.config.prefix}-${module.local.config.env_short}-appinsights"


  lock_enable = false

  # networking
  cidr_subnet_apim = ["10.1.161.0/24"]


  # apim
  apim_publisher_name = "pagoPA SelfCare UAT"
  apim_sku            = "Developer_1"

  # aks
  private_dns_name            = "selc.internal.uat.selfcare.pagopa.it"
  private_onboarding_dns_name = "selc-u-onboarding-ms-ca.calmsky-143987c1.westeurope.azurecontainerapps.io"
  # ca_suffix_dns_private_name      = "whitemoss-eb7ef327.westeurope.azurecontainerapps.io"
  ca_pnpg_suffix_dns_private_name = "thankfulsmoke-f977cdb9.westeurope.azurecontainerapps.io"

  # app_gateway
  app_gateway_api_certificate_name      = "api-uat-selfcare-pagopa-it"
  app_gateway_api_pnpg_certificate_name = "api-pnpg-uat-selfcare-pagopa-it"

  container_app = {
    min_replicas = module.local.config.container_app.min_replicas
    max_replicas = module.local.config.container_app.max_replicas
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
    cpu    = 0.5
    memory = "1Gi"
  }

  spring_boot_health_probes = [
    {
      httpGet = {
        path   = "/actuator/health"
        port   = 8080
        scheme = "HTTP"
      }
      timeoutSeconds      = 30
      type                = "Liveness"
      failureThreshold    = 3
      initialDelaySeconds = 1
    },
    {
      httpGet = {
        path   = "/actuator/health"
        port   = 8080
        scheme = "HTTP"
      }
      timeoutSeconds      = 30
      type                = "Readiness"
      failureThreshold    = 30
      initialDelaySeconds = 30
    },
    {
      httpGet = {
        path   = "/actuator/health"
        port   = 8080
        scheme = "HTTP"
      }
      timeoutSeconds      = 30
      type                = "Startup"
      failureThreshold    = 30
      initialDelaySeconds = 60
    }
  ]

  contracts_storage_accounts = {
    AR   = "sc${module.local.config.env_short}${module.local.config.location_short}ardocumentsst01"
    PNPG = "selc${module.local.config.env_short}${module.local.config.location_short}pnpgcheckoutst01"
  }

  app_settings = [
    {
      name  = "TENANT_SUPPORTED_TENANTS"
      value = join(",", keys(module.local.config.tenant_registry))
    },
    {
      name  = "JWT_TENANT_CLAIM_REQUIRED"
      value = "false"
    },
    {
      name = "SELFCARE_TENANT_DATA_ISOLATION"
      value = jsonencode({
        for tenant_id, tenant in module.local.config.tenant_registry :
        tenant_id => {
          jwt = {
            publicKeyEnvVar = "JWT_PUBLIC_KEY_${tenant_id}"
            issuers         = ["SPID", "PAGOPA"]
            audiences       = distinct([tenant.jwt_audience, trimprefix(tenant.api_uri, "https://")])
          }
          userRegistry = module.local.config.tenant_credential_resources[tenant_id].userRegistry
          storages = {
            contracts = {
              account   = local.contracts_storage_accounts[tenant_id]
              container = "sc-${module.local.config.env_short}-documents-blob"
              authentication = {
                type                   = "CONNECTION_STRING"
                connectionStringEnvVar = "CONTRACTS_STORAGE_CONNECTION_STRING_${tenant_id}"
              }
            }
          }
        }
      })
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "external-api"
    },
    {
      name  = "ALLOWED_SERVICE_TYPES"
      value = "onboarding-interceptor,external-interceptor"
    },
    {
      name  = "REST_CLIENT_READ_TIMEOUT"
      value = "60000"
    },
    {
      name  = "REST_CLIENT_CONNECT_TIMEOUT"
      value = "10000"
    },
    {
      name  = "MS_CORE_REST_CLIENT_CONNECT_TIMEOUT"
      value = "2000"
    },
    {
      name  = "MS_CORE_REST_CLIENT_READ_TIMEOUT"
      value = "10000"
    },
    {
      name  = "MS_PRODUCT_URL"
      value = "https://selc-${module.local.config.env_short}-product-ms-ca.${module.local.config.private_dns_name_domain}"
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
      name  = "MS_ONBOARDING_URL"
      value = "https://selc-${module.local.config.env_short}-onboarding-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_CORE_URL"
      value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_PARTY_REGISTRY_PROXY_URL"
      value = "https://selc-${module.local.config.env_short}-party-reg-proxy-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_PARTY_PROCESS_URL"
      value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "USERVICE_USER_REGISTRY_URL"
      value = "https://api.uat.pdv.pagopa.it/user-registry/v1"
    },
    {
      name  = "USERVICE_PARTY_MANAGEMENT_URL"
      value = "https://selc-${module.local.config.env_short}-institution-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "SELFCARE_USER_URL"
      value = "https://selc-${module.local.config.env_short}-user-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "MS_DOCUMENT_URL"
      value = "https://selc-${module.local.config.env_short}-document-ms-ca.${module.local.config.private_dns_name_domain}"
    },
    {
      name  = "KONECTA_RAW_CONTRACT"
      value = "true"
    },
    {
      name                = "USER_REGISTRY_API_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/user-registry-api-key"
    },
    {
      name                = "JWT_PUBLIC_KEY_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/jwt-public-key"
    },
    {
      name                = "CONTRACTS_STORAGE_CONNECTION_STRING_PNPG"
      key_vault_secret_id = "https://selc-${module.local.config.env_short}-pnpg-kv.vault.azure.net/secrets/web-storage-connection-string"
    }
  ]

  secrets_names = {
    "APPLICATIONINSIGHTS_CONNECTION_STRING"  = "appinsights-connection-string"
    "CONTRACTS_STORAGE_CONNECTION_STRING_AR" = "documents-storage-connection-string"
    "USER_REGISTRY_API_KEY_AR"               = "user-registry-api-key"
    "JWT_PUBLIC_KEY_AR"                      = "jwt-public-key"
  }

  probes = [
    {
      httpGet = {
        path   = "/actuator/health"
        port   = 8080
        scheme = "HTTP"
      }
      timeoutSeconds      = 30
      type                = "Liveness"
      failureThreshold    = 3
      initialDelaySeconds = 1
    },
    {
      httpGet = {
        path   = "/actuator/health"
        port   = 8080
        scheme = "HTTP"
      }
      timeoutSeconds      = 30
      type                = "Readiness"
      failureThreshold    = 30
      initialDelaySeconds = 30
    },
    {
      httpGet = {
        path   = "/actuator/health"
        port   = 8080
        scheme = "HTTP"
      }
      timeoutSeconds      = 30
      type                = "Startup"
      failureThreshold    = 30
      initialDelaySeconds = 60
    }
  ]
}
