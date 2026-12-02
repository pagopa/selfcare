terraform {
  required_providers {
    azurerm = {
      source  = "hashicorp/azurerm"
      version = "> 4.0.0"
    }

    pkcs12 = {
      source  = "chilicat/pkcs12"
      version = "0.4.0"
    }
  }
}
