Feature: Multitenancy - tenant resolved from JWT

  Scenario: AR token with AR header is accepted
    Given User login with username "j.doe" and password "test" on tenant "AR"
    And The following query params:
      | productId | prod-test |
    When I send a GET request to "/v2/product"
    Then The status code is 200

  Scenario: PNPG token with PNPG header is accepted and propagated to the PNPG downstream (product not seeded for PNPG)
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
