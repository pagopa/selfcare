# onboarding_worker

Container app of [onboarding-worker](../../../../apps/onboarding-worker/README.md) and its alerts.
One deployment for each environment serves both tenants, in the environment of the AR services.

It repeats the settings of `onboarding-functions/<env>-ar` that the shared activities read. While
both run the workflows, change them together.

Secrets are references to the Key Vault of each tenant. Service tokens come from the internal
listener of `auth-ms`, which can only be reached from the same Container Apps environment.

<!-- BEGIN_TF_DOCS -->
## Requirements

| Name | Version |
| ---- | ------- |
| <a name="requirement_terraform"></a> [terraform](#requirement\_terraform) | >= 1.10.0 |
| <a name="requirement_azurerm"></a> [azurerm](#requirement\_azurerm) | >= 4.0, < 5.0 |

## Providers

| Name | Version |
| ---- | ------- |
| <a name="provider_azurerm"></a> [azurerm](#provider\_azurerm) | 4.81.0 |

## Modules

| Name | Source | Version |
| ---- | ------ | ------- |
| <a name="module_container_app"></a> [container\_app](#module\_container\_app) | ../container_app_microservice | n/a |

## Resources

| Name | Type |
| ---- | ---- |
| [azurerm_monitor_scheduled_query_rules_alert_v2.this](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/resources/monitor_scheduled_query_rules_alert_v2) | resource |
| [azurerm_application_insights.this](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/data-sources/application_insights) | data source |
| [azurerm_monitor_action_group.this](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/data-sources/monitor_action_group) | data source |
| [azurerm_storage_account.contracts](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/data-sources/storage_account) | data source |
| [azurerm_user_assigned_identity.contracts](https://registry.terraform.io/providers/hashicorp/azurerm/latest/docs/data-sources/user_assigned_identity) | data source |

## Inputs

| Name | Description | Type | Default | Required |
| ---- | ----------- | ---- | ------- | :------: |
| <a name="input_alert_action_group_name"></a> [alert\_action\_group\_name](#input\_alert\_action\_group\_name) | Action group of the monitor resource group that receives the alerts. | `string` | `"SlackPagoPA"` | no |
| <a name="input_app_settings"></a> [app\_settings](#input\_app\_settings) | Settings that differ from the common ones. They must match the onboarding Function of the same environment as long as both run the workflows. | `map(string)` | `{}` | no |
| <a name="input_config"></a> [config](#input\_config) | Values of the environment: output "config" of \_modules/local-env, domain "ar". | <pre>object({<br/>    env                            = string<br/>    env_short                      = string<br/>    location                       = string<br/>    location_short                 = string<br/>    key_vault_name                 = string<br/>    key_vault_resource_group_name  = string<br/>    container_app_environment_name = string<br/>    ca_resource_group_name         = string<br/>    private_dns_name_domain        = string<br/>    strict_tenant_data_isolation   = bool<br/>    tenant_registry                = map(object({ jwt_audience = string }))<br/>    tenant_credential_resources    = map(object({ userRegistry = object({ apiKeyEnvVar = string }) }))<br/>    container_app                  = object({ cpu = number, memory = string })<br/>    quarkus_health_probes = list(object({<br/>      type                = string<br/>      timeoutSeconds      = number<br/>      failureThreshold    = number<br/>      initialDelaySeconds = number<br/>      httpGet             = object({ path = string, scheme = string, port = number })<br/>    }))<br/>    tags = map(string)<br/>  })</pre> | n/a | yes |
| <a name="input_image_tag"></a> [image\_tag](#input\_image\_tag) | Tag of the onboarding-worker image. | `string` | n/a | yes |
| <a name="input_paused"></a> [paused](#input\_paused) | Nothing is claimed while true. Work already accepted waits in the queue. | `bool` | n/a | yes |
| <a name="input_pnpg_contracts_container"></a> [pnpg\_contracts\_container](#input\_pnpg\_contracts\_container) | Blob container with the PNPG contracts, in the PNPG checkout storage account. | `string` | n/a | yes |
| <a name="input_replicas"></a> [replicas](#input\_replicas) | Fixed number of replicas. At least one: the queue is polled even without traffic. | `number` | n/a | yes |
| <a name="input_site_urls"></a> [site\_urls](#input\_site\_urls) | Public site of each tenant, without the final slash. Used in the links of the emails. | `object({ AR = string, PNPG = string })` | n/a | yes |
| <a name="input_user_registry_url"></a> [user\_registry\_url](#input\_user\_registry\_url) | Base URL of the PDV user registry. | `string` | n/a | yes |

## Outputs

No outputs.
<!-- END_TF_DOCS -->
