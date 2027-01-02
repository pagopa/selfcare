variable "config" {
  description = "Values of the environment: output \"config\" of _modules/local-env, domain \"ar\"."
  type = object({
    env                            = string
    env_short                      = string
    location                       = string
    location_short                 = string
    key_vault_name                 = string
    key_vault_resource_group_name  = string
    container_app_environment_name = string
    ca_resource_group_name         = string
    private_dns_name_domain        = string
    strict_tenant_data_isolation   = bool
    tenant_registry                = map(object({ jwt_audience = string }))
    tenant_credential_resources    = map(object({ userRegistry = object({ apiKeyEnvVar = string }) }))
    container_app                  = object({ cpu = number, memory = string })
    quarkus_health_probes = list(object({
      type                = string
      timeoutSeconds      = number
      failureThreshold    = number
      initialDelaySeconds = number
      httpGet             = object({ path = string, scheme = string, port = number })
    }))
    tags = map(string)
  })
}

variable "image_tag" {
  description = "Tag of the onboarding-worker image."
  type        = string
}

variable "replicas" {
  description = "Fixed number of replicas. At least one: the queue is polled even without traffic."
  type        = number

  validation {
    condition     = var.replicas >= 1
    error_message = "The worker needs at least one replica."
  }
}

variable "paused" {
  description = "Nothing is claimed while true. Work already accepted waits in the queue."
  type        = bool
}

variable "user_registry_url" {
  description = "Base URL of the PDV user registry."
  type        = string
}

variable "site_urls" {
  description = "Public site of each tenant, without the final slash. Used in the links of the emails."
  type        = object({ AR = string, PNPG = string })
}

variable "pnpg_contracts_container" {
  description = "Blob container with the PNPG contracts, in the PNPG checkout storage account."
  type        = string
}

variable "app_settings" {
  description = "Settings that differ from the common ones. They must match the onboarding Function of the same environment as long as both run the workflows."
  type        = map(string)
  default     = {}
}

variable "alert_action_group_name" {
  description = "Action group of the monitor resource group that receives the alerts."
  type        = string
  default     = "SlackPagoPA"
}
