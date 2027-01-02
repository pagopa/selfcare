mock_provider "azurerm" {
  mock_data "azurerm_user_assigned_identity" {
    defaults = {
      id        = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/test-rg/providers/Microsoft.ManagedIdentity/userAssignedIdentities/test"
      client_id = "00000000-0000-0000-0000-000000000001"
    }
  }

  mock_data "azurerm_application_insights" {
    defaults = {
      id = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/test-rg/providers/Microsoft.Insights/components/test"
    }
  }

  mock_data "azurerm_monitor_action_group" {
    defaults = {
      id = "/subscriptions/00000000-0000-0000-0000-000000000000/resourceGroups/test-rg/providers/Microsoft.Insights/actionGroups/test"
    }
  }
}

override_module {
  target = module.container_app
}

variables {
  config = {
    env                            = "dev"
    env_short                      = "d"
    location                       = "westeurope"
    location_short                 = "weu"
    key_vault_name                 = "selc-d-kv"
    key_vault_resource_group_name  = "selc-d-sec-rg"
    container_app_environment_name = "selc-d-cae-002"
    ca_resource_group_name         = "selc-d-container-app-002-rg"
    private_dns_name_domain        = "test.westeurope.azurecontainerapps.io"
    strict_tenant_data_isolation   = false
    tenant_registry = {
      AR   = { jwt_audience = "ar-audience" }
      PNPG = { jwt_audience = "pnpg-audience" }
    }
    tenant_credential_resources = {
      AR   = { userRegistry = { apiKeyEnvVar = "USER_REGISTRY_API_KEY_AR" } }
      PNPG = { userRegistry = { apiKeyEnvVar = "USER_REGISTRY_API_KEY_PNPG" } }
    }
    container_app         = { cpu = 0.5, memory = "1Gi" }
    quarkus_health_probes = []
    tags                  = {}
  }
  image_tag                = "sha-1234567"
  replicas                 = 1
  paused                   = true
  user_registry_url        = "https://pdv"
  site_urls                = { AR = "https://ar", PNPG = "https://pnpg" }
  pnpg_contracts_container = "contracts"
  app_settings             = { EMAIL_SERVICE_AVAILABLE_PNPG = "false" }
}

run "tenants_use_their_own_resources" {
  command = plan

  assert {
    condition = alltrue([
      for name, secret in local.secret_settings :
      startswith(secret, endswith(name, "_PNPG") ? "https://selc-d-pnpg-kv." : "https://selc-d-kv.")
    ])
    error_message = "A secret of a tenant must come from the Key Vault of that tenant."
  }

  assert {
    condition = alltrue([
      for tenant, definition in jsondecode(local.settings.TENANT_REGISTRY_JSON) :
      contains(keys(local.secret_settings), definition.mongo.connectionStringEnvVar) &&
      contains(keys(local.secret_settings), definition.userRegistry.apiKeyEnvVar) &&
      contains(keys(local.settings), definition.storages.contracts.authentication.managedIdentityClientIdEnvVar) &&
      endswith(definition.mongo.connectionStringEnvVar, "_${tenant}") &&
      definition.jwt.session.audience == "${lower(tenant)}-audience"
    ])
    error_message = "The tenant registry must only refer to variables that the container receives."
  }

  assert {
    condition     = length(setintersection(keys(local.settings), keys(local.secret_settings))) == 0
    error_message = "A variable cannot be both a literal and a secret."
  }
}

run "starts_paused_with_a_fixed_number_of_replicas" {
  command = plan

  assert {
    condition     = local.settings.ONBOARDING_WORKER_PAUSED == "true"
    error_message = "The first deployment must not claim any work."
  }

  assert {
    condition     = local.settings.EMAIL_SERVICE_AVAILABLE_PNPG == "false" && local.settings.EMAIL_SERVICE_AVAILABLE_AR == "true"
    error_message = "The settings of the environment must win over the common ones."
  }
}

run "reject_no_replicas" {
  command = plan

  variables {
    replicas = 0
  }

  expect_failures = [var.replicas]
}

run "alerts_watch_the_worker" {
  command = plan

  assert {
    condition = alltrue([
      for alert in azurerm_monitor_scheduled_query_rules_alert_v2.this :
      strcontains(one(alert.criteria).query, "cloud_RoleName == \"${local.settings.APPLICATIONINSIGHTS_ROLE_NAME}\"")
    ])
    error_message = "The alerts must read the logs that the worker writes with its role name."
  }
}
