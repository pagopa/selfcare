output "station_index_name" {
  description = "Name of the ANAC stations AI Search index"
  value       = "station-index-${var.domain}"
}

output "insurance_company_index_name" {
  description = "Name of the IVASS insurance companies AI Search index"
  value       = "insurance-company-index-${var.domain}"
}
