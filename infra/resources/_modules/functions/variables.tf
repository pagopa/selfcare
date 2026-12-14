variable "location" {
  type    = string
  default = "westeurope"
}

variable "tags" {
  type = map(any)
}

variable "functions_name" {
  type        = string
  description = "Name of the onboarding function app"
}

variable "service_plan_sku" {
  type        = string
  description = "SKU of the service plan for the function app"
  default     = "B2"
}

variable "subnet_cidr" {
  type        = list(string)
  description = "Network address space."
  default     = []
}

variable "always_on" {
  type        = bool
  description = "Always on for the function app"
  default     = false
}

variable "service_plan_worker_count" {
  type        = number
  description = "Worker count"
  default     = 1
}

variable "nat_resource_group_name" {
  type        = string
  description = "Name of NAT Resource Group"
}

variable "nat_gateway_name" {
  type        = string
  description = "Name of NAT Gateway"
}

variable "replication_type" {
  type        = string
  description = "Storage account replication type"
  default     = "LRS"
}

variable "app_settings" {
  type        = map(any)
  description = "Settings references to be set as app settings in the function app"
}

variable "user_assigned_identity_ids" {
  type        = list(string)
  description = "User-assigned identity IDs to attach to the Function App"
  default     = []
}

variable "vnet_resource_group_name" {
  type        = string
  description = "Name of the Virtual Network Resource Group"
}

variable "vnet_name" {
  type        = string
  description = "Name of the Virtual Network"
}

variable "private_endpoint_subnet_name" {
  type        = string
  description = "Name of the shared VNet subnet reserved for private endpoints"
}

variable "enable_function_app_public_network_access" {
  type        = bool
  description = "Temporarily keep public ingress enabled while verifying private endpoint access; set false for the final state"
  default     = false
}

variable "key_vault_id" {
  type = string
}

variable "additional_key_vault_ids" {
  type        = map(string)
  description = "Extra Key Vaults (map key => ID) the function system identity can read secrets from, e.g. one per tenant"
  default     = {}
}

variable "storage_account_name" {
  type        = string
  description = "Override of the Function storage account name (3-24 lowercase alphanumeric); defaults to the functions name without dashes plus 'sa'"
  default     = null
}

variable "function_key_secret_name" {
  type        = string
  description = "Name of the Key Vault secret that stores the function primary key; must be unique per Key Vault"
  default     = "fn-onboarding-primary-key"
}

variable "tenant_id" {
  description = "Azure tenant ID"
  type        = string
}

variable "application_insights_connection_string" {
  description = "Application Insights connection string for linking diagnostics"
  type        = string
  default     = null
}

variable "application_insights_key" {
  description = "Application Insights instrumentation key"
  type        = string
  default     = null
}

variable "application_insights_connection_string_secret_name" {
  description = "Key Vault secret name for the Application Insights connection string"
  type        = string
  default     = "appinsights-connection-string"
}
