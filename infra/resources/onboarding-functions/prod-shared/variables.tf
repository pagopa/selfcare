variable "enable_function_app_public_network_access" {
  type        = bool
  description = "Temporarily keep public ingress enabled while verifying private endpoint access; set false for the final state"
  default     = false
}

variable "parallel_run_disable_timers" {
  type        = bool
  description = "Disable the timer-triggered functions (Durable purge) on the shared app while it runs in parallel with the legacy ones; set false at cutover"
  default     = true
}
