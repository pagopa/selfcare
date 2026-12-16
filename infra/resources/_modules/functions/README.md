# functions

<!-- BEGIN_TF_DOCS -->
## Requirements

| Name | Version |
| ---- | ------- |
| <a name="requirement_azurerm"></a> [azurerm](#requirement\_azurerm) | ~> 4 |

## Providers

| Name | Version |
| ---- | ------- |
| <a name="provider_azurerm"></a> [azurerm](#provider\_azurerm) | 4.81.0 |

## Modules

| Name | Source | Version |
| ---- | ------ | ------- |
| <a name="module_onboarding_fn_snet"></a> [onboarding\_fn\_snet](#module\_onboarding\_fn\_snet) | github.com/pagopa/terraform-azurerm-v4.git//subnet | v10.17.0 |
| <a name="module_selc_onboarding_fn"></a> [selc\_onboarding\_fn](#module\_selc\_onboarding\_fn) | github.com/pagopa/terraform-azurerm-v4.git//function_app | v10.17.0 |

## Resources

| Name | Type |
| ---- | ---- |
| [azurerm_key_vault_access_policy.fn_additional_keyvault_access_policy](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/resources/key_vault_access_policy) | resource |
| [azurerm_key_vault_access_policy.fn_keyvault_access_policy](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/resources/key_vault_access_policy) | resource |
| [azurerm_key_vault_secret.fn_primary_key](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/resources/key_vault_secret) | resource |
| [azurerm_private_endpoint.onboarding_fn](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/resources/private_endpoint) | resource |
| [azurerm_resource_group.fn_rg](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/resources/resource_group) | resource |
| [azurerm_subnet_nat_gateway_association.fn_subnet_nat_gateway](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/resources/subnet_nat_gateway_association) | resource |
| [azurerm_key_vault_secret.appinsights_connection_string](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/data-sources/key_vault_secret) | data source |
| [azurerm_nat_gateway.fn_nat_gateway](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/data-sources/nat_gateway) | data source |
| [azurerm_private_dns_zone.privatelink_azurewebsites_net](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/data-sources/private_dns_zone) | data source |
| [azurerm_resource_group.fn_nat_rg](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/data-sources/resource_group) | data source |
| [azurerm_subnet.private_endpoints](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/data-sources/subnet) | data source |

## Inputs

| Name | Description | Type | Default | Required |
| ---- | ----------- | ---- | ------- | :------: |
| <a name="input_additional_key_vault_ids"></a> [additional\_key\_vault\_ids](#input\_additional\_key\_vault\_ids) | Extra Key Vaults (map key => ID) the function system identity can read secrets from, e.g. one per tenant | `map(string)` | `{}` | no |
| <a name="input_always_on"></a> [always\_on](#input\_always\_on) | Always on for the function app | `bool` | `false` | no |
| <a name="input_app_settings"></a> [app\_settings](#input\_app\_settings) | Settings references to be set as app settings in the function app | `map(any)` | n/a | yes |
| <a name="input_application_insights_connection_string"></a> [application\_insights\_connection\_string](#input\_application\_insights\_connection\_string) | Application Insights connection string for linking diagnostics | `string` | `null` | no |
| <a name="input_application_insights_connection_string_secret_name"></a> [application\_insights\_connection\_string\_secret\_name](#input\_application\_insights\_connection\_string\_secret\_name) | Key Vault secret name for the Application Insights connection string | `string` | `"appinsights-connection-string"` | no |
| <a name="input_application_insights_key"></a> [application\_insights\_key](#input\_application\_insights\_key) | Application Insights instrumentation key | `string` | `null` | no |
| <a name="input_enable_function_app_public_network_access"></a> [enable\_function\_app\_public\_network\_access](#input\_enable\_function\_app\_public\_network\_access) | Temporarily keep public ingress enabled while verifying private endpoint access; set false for the final state | `bool` | `false` | no |
| <a name="input_function_key_secret_name"></a> [function\_key\_secret\_name](#input\_function\_key\_secret\_name) | Name of the Key Vault secret that stores the function primary key; must be unique per Key Vault | `string` | `"fn-onboarding-primary-key"` | no |
| <a name="input_functions_name"></a> [functions\_name](#input\_functions\_name) | Name of the onboarding function app | `string` | n/a | yes |
| <a name="input_key_vault_id"></a> [key\_vault\_id](#input\_key\_vault\_id) | n/a | `string` | n/a | yes |
| <a name="input_location"></a> [location](#input\_location) | n/a | `string` | `"westeurope"` | no |
| <a name="input_nat_gateway_name"></a> [nat\_gateway\_name](#input\_nat\_gateway\_name) | Name of NAT Gateway | `string` | n/a | yes |
| <a name="input_nat_resource_group_name"></a> [nat\_resource\_group\_name](#input\_nat\_resource\_group\_name) | Name of NAT Resource Group | `string` | n/a | yes |
| <a name="input_private_endpoint_subnet_name"></a> [private\_endpoint\_subnet\_name](#input\_private\_endpoint\_subnet\_name) | Name of the shared VNet subnet reserved for private endpoints | `string` | n/a | yes |
| <a name="input_replication_type"></a> [replication\_type](#input\_replication\_type) | Storage account replication type | `string` | `"LRS"` | no |
| <a name="input_service_plan_sku"></a> [service\_plan\_sku](#input\_service\_plan\_sku) | SKU of the service plan for the function app | `string` | `"B2"` | no |
| <a name="input_service_plan_worker_count"></a> [service\_plan\_worker\_count](#input\_service\_plan\_worker\_count) | Worker count | `number` | `1` | no |
| <a name="input_storage_account_name"></a> [storage\_account\_name](#input\_storage\_account\_name) | Override of the Function storage account name (3-24 lowercase alphanumeric); defaults to the functions name without dashes plus 'sa' | `string` | `null` | no |
| <a name="input_subnet_cidr"></a> [subnet\_cidr](#input\_subnet\_cidr) | Network address space. | `list(string)` | `[]` | no |
| <a name="input_tags"></a> [tags](#input\_tags) | n/a | `map(any)` | n/a | yes |
| <a name="input_tenant_id"></a> [tenant\_id](#input\_tenant\_id) | Azure tenant ID | `string` | n/a | yes |
| <a name="input_user_assigned_identity_ids"></a> [user\_assigned\_identity\_ids](#input\_user\_assigned\_identity\_ids) | User-assigned identity IDs to attach to the Function App | `list(string)` | `[]` | no |
| <a name="input_vnet_name"></a> [vnet\_name](#input\_vnet\_name) | Name of the Virtual Network | `string` | n/a | yes |
| <a name="input_vnet_resource_group_name"></a> [vnet\_resource\_group\_name](#input\_vnet\_resource\_group\_name) | Name of the Virtual Network Resource Group | `string` | n/a | yes |

## Outputs

| Name | Description |
| ---- | ----------- |
| <a name="output_primary_key"></a> [primary\_key](#output\_primary\_key) | Primary key of the Function App, e.g. to copy it into the Key Vault of another tenant |
<!-- END_TF_DOCS -->
