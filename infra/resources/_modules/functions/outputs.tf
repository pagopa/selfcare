output "primary_key" {
  description = "Primary key of the Function App, e.g. to copy it into the Key Vault of another tenant"
  value       = module.selc_onboarding_fn.primary_key
  sensitive   = true
}
