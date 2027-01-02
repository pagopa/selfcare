###############################################################################
# Alerts based on the structured logs of the worker (see WorkflowEvents)
###############################################################################
locals {
  role_name                   = "onboarding-worker"
  monitor_resource_group_name = "${local.project}-monitor-rg"

  worker_events = <<-KQL
    traces
    | where cloud_RoleName == "${local.role_name}"
    | extend Event = extract(@"event=(\w+)", 1, message), Tenant = extract(@"tenant=(\w+)", 1, message)
  KQL

  alerts = {
    incidents = {
      description = "An onboarding, one of its steps, aggregates or notifications was not completed. Read the open incidents with GET /v1/workflow-executions of onboarding-ms, and the other events in the logs of the worker."
      query       = <<-KQL
        ${local.worker_events}
        | where Event in ("incident_opened", "command_not_applied", "optional_step_failed", "child_failed", "notification_failed")
      KQL
      window      = "PT5M"
      measure     = null
      aggregation = "Count"
      operator    = "GreaterThan"
      threshold   = 0
      dimensions  = ["Tenant", "Event"]
    }
    backlog = {
      description = "Accepted work has been waiting for more than ten minutes: the worker is paused, saturated or cannot use the database."
      query       = <<-KQL
        ${local.worker_events}
        | where Event == "backlog"
        | extend OldestDueSeconds = toint(extract(@"oldestDueSeconds=(\d+)", 1, message))
      KQL
      window      = "PT5M"
      measure     = "OldestDueSeconds"
      aggregation = "Maximum"
      operator    = "GreaterThan"
      threshold   = 600
      dimensions  = ["Tenant"]
    }
    # Every replica reports the backlog each minute, also when it is paused
    silent = {
      description = "The worker has not reported its queue for fifteen minutes: no replica is working."
      query       = <<-KQL
        ${local.worker_events}
        | where Event == "backlog"
      KQL
      window      = "PT15M"
      measure     = null
      aggregation = "Count"
      operator    = "LessThan"
      threshold   = 1
      dimensions  = []
    }
  }
}

data "azurerm_application_insights" "this" {
  name                = "${local.project}-appinsights"
  resource_group_name = local.monitor_resource_group_name
}

data "azurerm_monitor_action_group" "this" {
  name                = var.alert_action_group_name
  resource_group_name = local.monitor_resource_group_name
}

resource "azurerm_monitor_scheduled_query_rules_alert_v2" "this" {
  for_each = local.alerts

  name                    = "${local.name}-${each.key}"
  description             = each.value.description
  resource_group_name     = local.monitor_resource_group_name
  location                = var.config.location
  scopes                  = [data.azurerm_application_insights.this.id]
  severity                = 2
  auto_mitigation_enabled = true
  evaluation_frequency    = "PT5M"
  window_duration         = each.value.window
  tags                    = var.config.tags

  criteria {
    query                   = each.value.query
    metric_measure_column   = each.value.measure
    time_aggregation_method = each.value.aggregation
    operator                = each.value.operator
    threshold               = each.value.threshold

    dynamic "dimension" {
      for_each = each.value.dimensions
      content {
        name     = dimension.value
        operator = "Include"
        values   = ["*"]
      }
    }

    failing_periods {
      minimum_failing_periods_to_trigger_alert = 1
      number_of_evaluation_periods             = 1
    }
  }

  action {
    action_groups = [data.azurerm_monitor_action_group.this.id]
  }
}
