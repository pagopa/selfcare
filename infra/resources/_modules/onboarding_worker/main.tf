terraform {
  required_version = ">= 1.10.0"

  required_providers {
    azurerm = {
      source  = "hashicorp/azurerm"
      version = ">= 4.0, < 5.0"
    }
  }
}

locals {
  project = "selc-${var.config.env_short}"
  name    = "${local.project}-onboarding-worker"

  key_vault_names = {
    AR   = var.config.key_vault_name
    PNPG = "${local.project}-pnpg-kv"
  }

  # Contracts and email templates of each tenant, with the identity that can use them
  contracts = {
    AR = {
      account                 = "sc${var.config.env_short}${var.config.location_short}ardocumentsst01"
      account_resource_group  = "${local.project}-documents-storage-rg"
      container               = "sc-${var.config.env_short}-documents-blob"
      identity                = "${local.project}-ar-documents-storage-blob-managed-identity"
      identity_resource_group = "${local.project}-ar-user-managed-identity-rg"
    }
    PNPG = {
      account                 = "selc${var.config.env_short}${var.config.location_short}pnpgcheckoutst01"
      account_resource_group  = "${local.project}-${var.config.location_short}-pnpg-checkout-fe-rg"
      container               = var.pnpg_contracts_container
      identity                = "${local.project}-pnpg-documents-storage-blob-managed-identity"
      identity_resource_group = "${local.project}-pnpg-user-managed-identity-rg"
    }
  }

  # Every tenant has the same secrets, each in its own Key Vault
  tenant_secrets = {
    MONGODB_CONNECTION_STRING        = "mongodb-connection-string"
    USER_REGISTRY_API_KEY            = "user-registry-api-key"
    MAIL_SERVER_USERNAME             = "smtp-usr"
    MAIL_SERVER_PASSWORD             = "smtp-psw"
    MAIL_SENDER_ADDRESS              = "smtp-usr"
    ADDRESS_EMAIL_NOTIFICATION_ADMIN = "portal-admin-operator-email"
  }

  secret_settings = merge(
    {
      # Read at startup only: every query uses the connection of the tenant
      MONGODB_CONNECTION_URI = "https://${local.key_vault_names.AR}.vault.azure.net/secrets/mongodb-connection-string"
    },
    [
      for tenant, key_vault in local.key_vault_names : {
        for name, secret in local.tenant_secrets :
        "${name}_${tenant}" => "https://${key_vault}.vault.azure.net/secrets/${secret}"
      }
    ]...
  )

  tenant_registry = {
    for tenant, contracts in local.contracts : tenant => {
      mongo = {
        account                = "cosmos-${lower(tenant)}"
        database               = "selcOnboarding"
        connectionStringEnvVar = "MONGODB_CONNECTION_STRING_${tenant}"
      }
      jwt = {
        session = {
          audience = var.config.tenant_registry[tenant].jwt_audience
        }
      }
      userRegistry = var.config.tenant_credential_resources[tenant].userRegistry
      storages = {
        contracts = {
          account    = data.azurerm_storage_account.contracts[tenant].name
          container  = contracts.container
          pathPrefix = ""
          authentication = {
            type                          = "MANAGED_IDENTITY"
            managedIdentityClientIdEnvVar = "BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_CONTRACT_${tenant}"
          }
        }
      }
    }
  }

  tenant_settings = merge([
    for tenant, site_url in var.site_urls : {
      "BLOB_STORAGE_MANAGED_IDENTITY_CLIENT_ID_CONTRACT_${tenant}" = data.azurerm_user_assigned_identity.contracts[tenant].client_id
      # Auth runs in the same environment and issues the service tokens of both tenants
      "M2M_TOKEN_ENDPOINT_${tenant}"                     = "http://${local.project}-auth-ms-ca:8082/token/service"
      "SELFCARE_URL_${tenant}"                           = site_url
      "SELFCARE_ADMIN_NOTIFICATION_URL_${tenant}"        = "${site_url}/dashboard/admin/onboarding/"
      "MAIL_ONBOARDING_URL_${tenant}"                    = "${site_url}/onboarding/"
      "MAIL_ONBOARDING_CONFIRMATION_LINK_${tenant}"      = "${site_url}/onboarding/confirm?jwt="
      "MAIL_USER_CONFIRMATION_LINK_${tenant}"            = "${site_url}/onboarding/confirm?add-user=true&jwt="
      "MAIL_CONTRACT_UPDATE_CONFIRMATION_LINK_${tenant}" = "${site_url}/onboarding/confirm?contract-update=true&jwt="
      "MAIL_ONBOARDING_REJECTION_LINK_${tenant}"         = "${site_url}/onboarding/cancel?jwt="
    }
  ]...)

  common_settings = {
    JAVA_TOOL_OPTIONS             = "-javaagent:applicationinsights-agent.jar"
    APPLICATIONINSIGHTS_ROLE_NAME = local.role_name

    ONBOARDING_WORKER_PAUSED = tostring(var.paused)

    TENANT_SUPPORTED_TENANTS              = "AR,PNPG"
    TENANT_REGISTRY_JSON                  = jsonencode(local.tenant_registry)
    SELFCARE_TENANT_STRICT_DATA_ISOLATION = tostring(var.config.strict_tenant_data_isolation)
    M2M_ALLOW_INSECURE_HTTP               = "true"

    USER_REGISTRY_URL     = var.user_registry_url
    MS_USER_URL           = "https://${local.project}-user-ms-ca.${var.config.private_dns_name_domain}"
    MS_CORE_URL           = "https://${local.project}-institution-ms-ca.${var.config.private_dns_name_domain}"
    MS_DOCUMENT_URL       = "https://${local.project}-document-ms-ca.${var.config.private_dns_name_domain}"
    MS_PRODUCT_URL        = "https://${local.project}-product-ms-ca.${var.config.private_dns_name_domain}"
    MS_PARTY_REGISTRY_URL = "https://${local.project}-party-reg-proxy-ca.${var.config.private_dns_name_domain}"

    FORCE_INSTITUTION_PERSIST_AR   = "false"
    FORCE_INSTITUTION_PERSIST_PNPG = "true"
    NOTIFICATIONS_ENABLED_AR       = "true"
    NOTIFICATIONS_ENABLED_PNPG     = "false"

    PAGOPA_SIGNATURE_SOURCE = "namirial"

    MAIL_SERVER_HOST              = "smtps.pec.aruba.it"
    MAIL_SERVER_PORT              = "465"
    MAIL_DESTINATION_TEST_ADDRESS = "pectest@pec.pagopa.it"
    EMAIL_SERVICE_AVAILABLE_AR    = "true"
    EMAIL_SERVICE_AVAILABLE_PNPG  = "true"
    PAGOPA_LOGO_ENABLE_AR         = "true"
    PAGOPA_LOGO_ENABLE_PNPG       = "false"
    USER_MS_SEND_MAIL_AR          = "false"
    USER_MS_SEND_MAIL_PNPG        = "false"

    MAIL_TEMPLATE_COMPLETE_PATH_AR                        = "contracts/template/mail/onboarding-complete/1.0.0.json"
    MAIL_TEMPLATE_COMPLETE_PATH_PNPG                      = "resources/templates/email/onboarding_1.0.0.json"
    MAIL_TEMPLATE_REGISTRATION_PATH_AR                    = "contracts/template/mail/onboarding-request/1.0.4.json"
    MAIL_TEMPLATE_REGISTRATION_PATH_PNPG                  = "contracts/template/mail/onboarding-request/1.0.1.json"
    MAIL_TEMPLATE_REGISTRATION_AGGREGATOR_PATH_AR         = "contracts/template/mail/onboarding-request-aggregator/1.0.2.json"
    MAIL_TEMPLATE_REGISTRATION_AGGREGATOR_PATH_PNPG       = "contracts/template/mail/onboarding-request-aggregator/1.0.1.json"
    MAIL_TEMPLATE_REGISTRATION_USER_PATH_AR               = "contracts/template/mail/onboarding-request-admin/1.0.1.json"
    MAIL_TEMPLATE_REGISTRATION_USER_PATH_PNPG             = "contracts/template/mail/onboarding-request-admin/1.0.0.json"
    MAIL_TEMPLATE_REGISTRATION_USER_NEW_MANAGER_PATH_AR   = "contracts/template/mail/onboarding-request-manager/1.0.1.json"
    MAIL_TEMPLATE_REGISTRATION_USER_NEW_MANAGER_PATH_PNPG = "contracts/template/mail/onboarding-request-manager/1.0.0.json"
    MAIL_TEMPLATE_AGGREGATE_COMPLETE_PATH                 = "contracts/template/mail/onboarding-complete-aggregate/1.0.0.json"
    MAIL_TEMPLATE_AUTOCOMPLETE_PATH                       = "contracts/template/mail/import-massivo-io/1.0.0.json"
    MAIL_TEMPLATE_CONTRACT_UPDATE_CAMPAIGN_PATH           = "contracts/template/mail/contract-update-campaign/1.0.0.json"
    MAIL_TEMPLATE_CONTRACT_UPDATE_COMPLETE_PATH           = "contracts/template/mail/contract-update-complete/1.0.0.json"
    MAIL_TEMPLATE_CONTRACT_UPDATE_REQUEST_PATH            = "contracts/template/mail/contract-update-request/1.0.0.json"
    MAIL_TEMPLATE_DELEGATION_NOTIFICATION_PATH            = "contracts/template/mail/delegation-notification/1.0.0.json"
    MAIL_TEMPLATE_FD_COMPLETE_NOTIFICATION_PATH           = "contracts/template/mail/onboarding-complete-fd/1.0.0.json"
    MAIL_TEMPLATE_NOTIFICATION_PATH                       = "contracts/template/mail/onboarding-notification/1.0.0.json"
    MAIL_TEMPLATE_PT_COMPLETE_PATH                        = "contracts/template/mail/registration-complete-pt/1.0.0.json"
    MAIL_TEMPLATE_REGISTRATION_NOTIFICATION_ADMIN_PATH    = "contracts/template/mail/registration-notification-admin/1.0.0.json"
    MAIL_TEMPLATE_REGISTRATION_REQUEST_PT_PATH            = "contracts/template/mail/registration-request-pt/1.0.0.json"
    MAIL_TEMPLATE_REJECT_PATH                             = "contracts/template/mail/onboarding-refused/1.0.0.json"
    MAIL_TEMPLATE_USER_COMPLETE_NOTIFICATION_PATH         = "contracts/template/mail/onboarding-complete-user/1.0.0.json"
  }

  settings = merge(local.common_settings, local.tenant_settings, var.app_settings)
}

data "azurerm_storage_account" "contracts" {
  for_each = local.contracts

  name                = each.value.account
  resource_group_name = each.value.account_resource_group
}

data "azurerm_user_assigned_identity" "contracts" {
  for_each = local.contracts

  name                = each.value.identity
  resource_group_name = each.value.identity_resource_group
}

# Not published in APIM: the only endpoint is /q/health
module "container_app" {
  source = "../container_app_microservice"

  env_short           = var.config.env_short
  resource_group_name = var.config.ca_resource_group_name
  container_app = {
    min_replicas = var.replicas
    max_replicas = var.replicas
    scale_rules  = []
    cpu          = var.config.container_app.cpu
    memory       = var.config.container_app.memory
  }
  container_app_name             = local.name
  container_app_environment_name = var.config.container_app_environment_name
  image_name                     = "selfcare-onboarding-worker"
  image_tag                      = var.image_tag
  app_settings = concat(
    [for name, value in local.settings : { name = name, value = value }],
    [for name, secret_id in local.secret_settings : { name = name, key_vault_secret_id = secret_id }]
  )
  secrets_names = {
    APPLICATIONINSIGHTS_CONNECTION_STRING = "appinsights-connection-string"
  }
  key_vault_resource_group_name = var.config.key_vault_resource_group_name
  key_vault_name                = var.config.key_vault_name
  probes                        = var.config.quarkus_health_probes
  tags                          = var.config.tags

  additional_user_assigned_identity_ids = [
    for tenant in sort(keys(local.contracts)) : data.azurerm_user_assigned_identity.contracts[tenant].id
  ]
}
