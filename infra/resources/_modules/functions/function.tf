resource "azurerm_resource_group" "fn_rg" {
  name     = "${var.functions_name}-rg"
  location = var.location
  tags     = var.tags
}

module "onboarding_fn_snet" {
  count  = var.subnet_cidr != null && length(var.subnet_cidr) > 0 ? 1 : 0
  source = "github.com/pagopa/terraform-azurerm-v4.git//subnet?ref=v10.17.0"

  name                 = format("%s-snet", var.functions_name)
  resource_group_name  = var.vnet_resource_group_name
  virtual_network_name = var.vnet_name
  address_prefixes     = var.subnet_cidr

  delegation = {
    name = "default"
    service_delegation = {
      name    = "Microsoft.Web/serverFarms"
      actions = ["Microsoft.Network/virtualNetworks/subnets/action"]
    }
  }
}

data "azurerm_subnet" "private_endpoints" {
  name                 = var.private_endpoint_subnet_name
  virtual_network_name = var.vnet_name
  resource_group_name  = var.vnet_resource_group_name
}

data "azurerm_private_dns_zone" "privatelink_azurewebsites_net" {
  name                = "privatelink.azurewebsites.net"
  resource_group_name = var.vnet_resource_group_name
}

module "selc_onboarding_fn" {
  source = "github.com/pagopa/terraform-azurerm-v4.git//function_app?ref=v10.17.0"

  name                = var.functions_name
  location            = azurerm_resource_group.fn_rg.location
  resource_group_name = azurerm_resource_group.fn_rg.name

  enable_healthcheck                       = false
  always_on                                = var.always_on
  subnet_id                                = module.onboarding_fn_snet[0].id
  application_insights_instrumentation_key = local.resolved_appinsights_key
  java_version                             = "17"
  runtime_version                          = "~4"
  minimum_tls_version                      = "1.2"

  system_identity_enabled                   = true
  user_identity_ids                         = var.user_assigned_identity_ids
  storage_account_name                      = coalesce(var.storage_account_name, replace("${var.functions_name}-sa", "-", ""))
  export_keys                               = true
  app_service_plan_type                     = local.app_service_plan_info.type
  app_service_plan_info                     = local.app_service_plan_info
  storage_account_info                      = local.storage_account_info
  enable_function_app_public_network_access = var.enable_function_app_public_network_access

  app_settings = local.app_settings

  tags = var.tags
}

resource "azurerm_private_endpoint" "onboarding_fn" {
  name                = "${var.functions_name}-pep"
  location            = azurerm_resource_group.fn_rg.location
  resource_group_name = azurerm_resource_group.fn_rg.name
  subnet_id           = data.azurerm_subnet.private_endpoints.id

  private_service_connection {
    name                           = "${var.functions_name}-private-link"
    private_connection_resource_id = module.selc_onboarding_fn.id
    is_manual_connection           = false
    subresource_names              = ["sites"]
  }

  private_dns_zone_group {
    name                 = "default"
    private_dns_zone_ids = [data.azurerm_private_dns_zone.privatelink_azurewebsites_net.id]
  }

  tags = var.tags
}

# The host storage managed identity and its RBAC assignments are centrally
# managed by infra/core/_modules/user_managed_identity.

resource "azurerm_key_vault_access_policy" "fn_keyvault_access_policy" {
  key_vault_id = var.key_vault_id
  tenant_id    = var.tenant_id
  object_id    = module.selc_onboarding_fn.system_identity_principal

  secret_permissions = [
    "Get",
  ]
}

resource "azurerm_key_vault_access_policy" "fn_additional_keyvault_access_policy" {
  for_each = var.additional_key_vault_ids

  key_vault_id = each.value
  tenant_id    = var.tenant_id
  object_id    = module.selc_onboarding_fn.system_identity_principal

  secret_permissions = [
    "Get",
  ]
}

resource "azurerm_key_vault_secret" "fn_primary_key" {
  name         = var.function_key_secret_name
  value        = module.selc_onboarding_fn.primary_key
  content_type = "text/plain"
  key_vault_id = var.key_vault_id
}

data "azurerm_resource_group" "fn_nat_rg" {
  name = var.nat_resource_group_name
}

data "azurerm_nat_gateway" "fn_nat_gateway" {
  name                = var.nat_gateway_name
  resource_group_name = data.azurerm_resource_group.fn_nat_rg.name
}

resource "azurerm_subnet_nat_gateway_association" "fn_subnet_nat_gateway" {
  subnet_id      = module.onboarding_fn_snet[0].id
  nat_gateway_id = data.azurerm_nat_gateway.fn_nat_gateway.id
}

data "azurerm_key_vault_secret" "appinsights_connection_string" {
  count = var.application_insights_connection_string == null ? 1 : 0

  name         = var.application_insights_connection_string_secret_name
  key_vault_id = var.key_vault_id
}

locals {
  # Workaround for CVE-2026-114938 (Java4Shell) - OpenJDK AVX-512 VBMI Base64 intrinsic bug.
  # On Dedicated/Premium Azure Functions plans, JAVA_OPTS is expanded by worker.config.json (%JAVA_OPTS%).
  java4shell_mitigation = {
    name  = "JAVA_OPTS"
    value = "-XX:-UseBASE64Intrinsics"
  }

  existing_java_opts = trimspace(tostring(lookup(var.app_settings, local.java4shell_mitigation.name, "")))

  app_settings = merge(
    var.app_settings,
    {
      (local.java4shell_mitigation.name) = strcontains(local.existing_java_opts, local.java4shell_mitigation.value) ? local.existing_java_opts : trimspace("${local.existing_java_opts} ${local.java4shell_mitigation.value}")
    }
  )

  resolved_appinsights_connection_string = var.application_insights_connection_string != null ? var.application_insights_connection_string : data.azurerm_key_vault_secret.appinsights_connection_string[0].value
  resolved_appinsights_key = var.application_insights_key != null ? var.application_insights_key : element([
    for part in split(";", local.resolved_appinsights_connection_string) : trimprefix(part, "InstrumentationKey=")
    if startswith(part, "InstrumentationKey=")
  ], 0)

  app_service_plan_info = {
    type                         = "internal"
    kind                         = "Linux"
    sku_size                     = var.service_plan_sku
    maximum_elastic_worker_count = 0
    worker_count                 = var.service_plan_worker_count
    zone_balancing_enabled       = false
  }

  storage_account_info = {
    account_kind                      = "StorageV2"
    account_tier                      = "Standard"
    account_replication_type          = var.replication_type
    access_tier                       = "Hot"
    advanced_threat_protection_enable = true
    use_legacy_defender_version       = false
    public_network_access_enabled     = false
  }
}
