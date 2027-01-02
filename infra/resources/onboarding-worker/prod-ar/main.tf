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
  container_app_cpu              = 1.25
  container_app_memory           = "2.5Gi"
}

# One worker for both tenants, next to the services it calls. The workflowExecutions collections are
# created by the onboarding-ms stacks.
module "onboarding_worker" {
  source = "../../_modules/onboarding_worker"

  config    = module.local.config
  image_tag = var.image_tag
  replicas  = 2
  paused    = true

  user_registry_url = "https://api.pdv.pagopa.it/user-registry/v1"
  site_urls = {
    AR   = "https://selfcare.pagopa.it"
    PNPG = "https://imprese.notifichedigitali.it"
  }
  pnpg_contracts_container = "$web"

  app_settings = {
    # Emails go to their real recipients
    MAIL_DESTINATION_TEST            = "false"
    USER_MS_SEND_MAIL_AR             = "true"
    MAIL_USER_CONFIRMATION_LINK_PNPG = "https://imprese.notifichedigitali.it/onboarding/confirm?jwt=%s#add-user=true"
  }
}
