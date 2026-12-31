module "local" {
  source = "../../_modules/local-env"

  env       = "dev"
  env_short = "d"
  domain    = "ar"

  dns_zone_prefix                = "dev.selfcare"
  api_dns_zone_prefix            = "api.dev.selfcare"
  private_dns_name_domain        = "whitemoss-eb7ef327.westeurope.azurecontainerapps.io"
  container_app_environment_name = "selc-d-cae-002"
  ca_resource_group_name         = "selc-d-container-app-002-rg"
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
    AR   = "https://dev.selfcare.pagopa.it"
    PNPG = "https://imprese.dev.notifichedigitali.it"
  }
  pnpg_contracts_container = "selc-d-contracts-blob"

  app_settings = {
    # No PNPG mailbox in this environment
    EMAIL_SERVICE_AVAILABLE_PNPG = "false"
    # TEMPORARY SELC-9929: remove when institution-ms supports multiple institution types per product.
    SKIP_PERSIST_ON_EXISTING_RTP_ONBOARDING = "true"
  }
}
