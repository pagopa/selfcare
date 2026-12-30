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
  container_app_max_replicas     = 5
  container_app_desired_replicas = "3"
  container_app_cpu              = 1.25
  container_app_memory           = "2.5Gi"
}


locals {

  registry_proxy_container_app = {
    min_replicas = module.local.config.container_app.min_replicas
    max_replicas = module.local.config.container_app.max_replicas
    scale_rules  = module.local.config.container_app.scale_rules
    cpu          = 1.0
    memory       = "2Gi"
  }

  spring_boot_health_probes = [
    {
      httpGet = {
        path   = "/actuator/health/liveness"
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
        path   = "/actuator/health/readiness"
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
        path   = "/actuator/health/readiness"
        port   = 8080
        scheme = "HTTP"
      }
      timeoutSeconds      = 30
      type                = "Startup"
      failureThreshold    = 30
      initialDelaySeconds = 60
    }
  ]

  registry_proxy_app_settings = [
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
      name = "SELFCARE_TENANT_DATA_ISOLATION"
      value = jsonencode({
        PNPG = {
          jwt = {
            publicKeyEnvVar = "JWT_PUBLIC_KEY_PNPG"
            session         = { audience = module.local.config.tenant_registry["PNPG"].jwt_audience }
            issuers         = ["SPID", "PAGOPA"]
            audiences       = ["imprese.notifichedigitali.it", "api-pnpg.selfcare.pagopa.it"]
          }
          registryProxy = {
            search = null
            nationalRegistries = {
              endpoint     = "https://api-selcpg.notifichedigitali.it/national-registries-private"
              apiKeyEnvVar = "NATIONAL_REGISTRY_API_KEY_PNPG"
            }
            pdnd = {
              clientIdEnvVar   = "PDND_INFOCAMERE_CLIENT_ID_PNPG"
              privateKeyEnvVar = "PDND_INFOCAMERE_PRIVATE_KEY_PNPG"
              kidEnvVar        = "PDND_INFOCAMERE_KID_PNPG"
              purposeIdEnvVar  = "PDND_INFOCAMERE_PURPOSE_ID_PNPG"
              audience         = "auth.interop.pagopa.it/client-assertion"
            }
            pdndInvitalia     = null
            invitaliaProducts = []
          }
        }
      })
    },
    {
      name  = "JAVA_TOOL_OPTIONS"
      value = "-javaagent:applicationinsights-agent.jar -XX:-UseBASE64Intrinsics -Djava.net.preferIPv4Stack=true -Dnetworkaddress.cache.ttl=30 -Dnetworkaddress.cache.negative.ttl=1 -XX:MaxRAMPercentage=75.0"
    },
    {
      name  = "APPLICATIONINSIGHTS_INSTRUMENTATION_LOGGING_LEVEL"
      value = "WARN"
    },
    {
      name  = "APPLICATIONINSIGHTS_ROLE_NAME"
      value = "registry-proxy"
    },
    {
      name  = "MS_PARTY_REGISTRY_PROXY_LOG_LEVEL"
      value = "DEBUG"
    },
    {
      name  = "MOCK_OPEN_DATA_ENABLED"
      value = "false"
    },
    {
      name  = "IPA_INSTITUTION_STARTUP_INDEXING_ENABLED"
      value = "true"
    },
    {
      name  = "MOCK_OPEN_DATA_URL"
      value = "https://selc${module.local.config.env_short}weupnpgcheckoutst01.z6.web.core.windows.net/resources"
    },
    {
      name  = "MOCK_OPEN_DATA_INSTITUTION_ENDPOINT"
      value = "/institutions-open-data-mock.csv"
    },
    {
      name  = "MOCK_OPEN_DATA_CATEGORY_ENDPOINT"
      value = "/categories-open-data-mock.csv"
    },
    {
      name  = "MOCK_OPEN_DATA_AOO_ENDPOINT"
      value = "/aoo-open-data-mock.csv"
    },
    {
      name  = "MOCK_OPEN_DATA_UO_ENDPOINT"
      value = "/uo-open-data-mock.csv"
    },
    {
      name  = "INFO_CAMERE_URL"
      value = "https://icapiscl.infocamere.it"
    },
    {
      name  = "INFO_CAMERE_INSTITUTIONS_BY_LEGAL_ENDPOINT"
      value = "/ic/ce/wspa/wspa/rest/listaLegaleRappresentante/{taxId}"
    },
    {
      name  = "INFO_CAMERE_AUTHENTICATION_ENDPOINT"
      value = "/ic/ce/wspa/wspa/rest/authentication"
    },
    {
      name  = "PDND_BASE_URL"
      value = "https://auth.interop.pagopa.it"
    },
    {
      name  = "IVASS_BASE_URL"
      value = "https://infostat-ivass.bancaditalia.it"
    },
    {
      name  = "IVASS_SOURCE"
      value = "azure"
    },
    {
      name  = "REDIS_URL"
      value = "selc-${module.local.config.env_short}-weu-pnpg-redis.redis.cache.windows.net"
    },
    {
      name  = "REDIS_PORT"
      value = "6380"
    }
  ]

  secrets_names = {
    "BLOB_STORAGE_CONN_STRING"              = "web-storage-connection-string"
    "NATIONAL_REGISTRY_API_KEY_PNPG"        = "national-registry-api-key"
    "APPLICATIONINSIGHTS_CONNECTION_STRING" = "appinsights-connection-string"
    "JWT_PUBLIC_KEY_PNPG"                   = "jwt-public-key"
    "PDND_INFOCAMERE_PRIVATE_KEY_PNPG"      = "infocamere-interop-certificate-client-private-key"
    "PDND_INFOCAMERE_CLIENT_ID_PNPG"        = "infocamere-interop-client-id"
    "PDND_INFOCAMERE_KID_PNPG"              = "infocamere-interop-kid"
    "PDND_INFOCAMERE_PURPOSE_ID_PNPG"       = "infocamere-interop-purpose-id"
    "REDIS_PASSWORD"                        = "redis-primary-access-key"
  }

  app_settings = local.registry_proxy_app_settings

  probes = [
    {
      httpGet = {
        path   = "/actuator/health/liveness"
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
        path   = "/actuator/health/readiness"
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
        path   = "/actuator/health/readiness"
        port   = 8080
        scheme = "HTTP"
      }
      timeoutSeconds      = 30
      failureThreshold    = 30
      type                = "Startup"
      initialDelaySeconds = 60
    }
  ]
}


###############################################################################
# Container App
###############################################################################

module "container_app_registry_proxy_ms" {
  source = "../../_modules/container_app_microservice"

  env_short                      = module.local.config.env_short
  resource_group_name            = module.local.config.ca_resource_group_name
  container_app                  = module.local.config.container_app
  container_app_name             = "selc-${module.local.config.env_short}-pnpg-party-reg-proxy"
  container_app_environment_name = module.local.config.container_app_environment_name
  image_name                     = "selfcare-registry-proxy-ms"
  image_tag                      = var.image_tag
  app_settings                   = local.app_settings
  secrets_names                  = local.secrets_names
  workload_profile_name          = null
  key_vault_resource_group_name  = module.local.config.key_vault_resource_group_name
  key_vault_name                 = module.local.config.key_vault_name
  probes                         = local.probes
  tags                           = module.local.config.tags
}
