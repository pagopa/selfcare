
###############################################################################
# APIM
###############################################################################

locals {
  # set to false to roll back to the legacy PNPG Container App
  pnpg_served_by_ar = true
}

module "apim" {
  source = "../../_modules/apim_external_api"

  prefix                           = module.local.config.prefix
  env                              = module.local.config.env
  env_short                        = module.local.config.env_short
  location                         = module.local.config.location
  tags                             = module.local.config.tags
  location_short                   = module.local.config.location_short
  domain                           = module.local.config.domain
  dns_zone_prefix                  = module.local.config.dns_zone_prefix
  external_domain                  = module.local.config.external_domain
  ca_suffix_dns_private_name       = module.local.config.private_dns_name_domain
  apim_publisher_name              = local.apim_publisher_name
  apim_sku                         = local.apim_sku
  private_dns_name                 = local.private_dns_name
  private_onboarding_dns_name      = local.private_onboarding_dns_name
  cidr_subnet_apim                 = local.cidr_subnet_apim
  app_gateway_api_certificate_name = local.app_gateway_api_certificate_name
  ca_pnpg_suffix_dns_private_name  = local.ca_pnpg_suffix_dns_private_name
  developer_path                   = "${path.module}/developer"
  tenant_registry                  = module.local.config.tenant_registry
  pnpg_onboarding_ms_backend_url   = local.pnpg_served_by_ar ? "https://selc-${module.local.config.env_short}-onboarding-ms-ca.${module.local.config.private_dns_name_domain}/v1/" : null
}