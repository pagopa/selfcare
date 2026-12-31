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
}

# One worker for both tenants, next to the services it calls. The workflowExecutions collections are
# created by the onboarding-ms stacks.
module "onboarding_worker" {
  source = "../../_modules/onboarding_worker"

  config    = module.local.config
  image_tag = var.image_tag
  replicas  = 1
  paused    = true

  user_registry_url = "https://api.uat.pdv.pagopa.it/user-registry/v1"
  site_urls = {
    AR   = "https://uat.selfcare.pagopa.it"
    PNPG = "https://imprese.uat.notifichedigitali.it"
  }
  pnpg_contracts_container = "$web"
}
