Feature: Multitenancy - tenant resolved from JWT

  Scenario: AR token with AR header is accepted
    Given User login with username "j.doe" and password "test" on tenant "AR"
    And The following query params:
      | productId | prod-test |
    When I send a GET request to "/v2/product"
    Then The status code is 200

  Scenario: PNPG token with PNPG header is accepted and the downstream has no product for PNPG
    Given User login with username "j.doe" and password "test" on tenant "PNPG"
    And The following query params:
      | productId | prod-test |
    When I send a GET request to "/v2/product"
    Then The status code is 404

  Scenario: AR token with PNPG header is rejected
    Given User login with username "j.doe" and password "test" on tenant "AR"
    And The X-Tenant-Id header is "PNPG"
    And The following query params:
      | productId | prod-test |
    When I send a GET request to "/v2/product"
    Then The status code is 400

  Scenario: PNPG token with AR header is rejected
    Given User login with username "j.doe" and password "test" on tenant "PNPG"
    And The X-Tenant-Id header is "AR"
    And The following query params:
      | productId | prod-test |
    When I send a GET request to "/v2/product"
    Then The status code is 400

  Scenario: Unknown tenant is rejected
    Given User login with username "j.doe" and password "test" on tenant "XX"
    And The following query params:
      | productId | prod-test |
    When I send a GET request to "/v2/product"
    Then The status code is 400

  Scenario: Bad token is unauthorized
    Given A bad jwt token
    And The following query params:
      | productId | prod-test |
    When I send a GET request to "/v2/product"
    Then The status code is 401

  Scenario: AR request reaches the registry-proxy base URL
    Given User login with username "j.doe" and password "test" on tenant "AR"
    When I send a GET request to "/v2/institutions/ipa?search=Ferrara&category=L6&page=0&pageSize=20"
    Then The status code is 200
    And The response body contains:
      | items[0].id          | ipa-c-d548        |
      | items[0].description | Comune di Ferrara |

  Scenario: PNPG request reaches the registry-proxy base URL with X-Tenant-Id PNPG
    Given User login with username "j.doe" and password "test" on tenant "PNPG"
    When I send a GET request to "/v2/institutions/ipa?search=Ferrara&category=L6&page=0&pageSize=20"
    Then The status code is 200
    And The response body contains:
      | items[0].id          | ipa-c-d548-pnpg          |
      | items[0].description | Comune di Ferrara (PNPG) |

  Scenario: AR request calls PDV with the AR API key
    Given User login with username "j.doe" and password "test" on tenant "AR"
    And The following request body:
    """
      {
        "taxCode": "VRDMRA22T71F205A"
      }
    """
    When I send a POST request to "/v1/users/search-user"
    Then The status code is 200
    And The response body contains:
      | id | 6f8b2d3a-4c1e-44d8-bf92-1a7f8e2c3d5b |

  Scenario: PNPG request calls PDV with the PNPG API key and X-Tenant-Id PNPG
    Given User login with username "j.doe" and password "test" on tenant "PNPG"
    And The following request body:
    """
      {
        "taxCode": "VRDMRA22T71F205A"
      }
    """
    When I send a POST request to "/v1/users/search-user"
    Then The status code is 200
    And The response body contains:
      | id | 0a5f1c7e-9b2d-4e3a-8c6f-2d1b7e9a4f30 |
