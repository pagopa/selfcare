@Onboarding
Feature: Tenant isolation AR / PNPG

  Scenario Outline: An onboarding is readable only by its own tenant
    When I send a GET request to "/<id>" with tenant header "<tenant>" and token of tenant "<tenant>"
    Then the response status code should be <status>

    Examples:
      | id                                   | tenant | status |
      | 89ad7142-24bb-48ad-8504-9c9231137e85 | AR     | 200    |
      | 89ad7142-24bb-48ad-8504-9c9231137e85 | PNPG   | 404    |
      | 5d1f6c7e-3b2a-4e8f-9a10-0c2b3d4e5f60 | PNPG   | 200    |
      | 5d1f6c7e-3b2a-4e8f-9a10-0c2b3d4e5f60 | AR     | 404    |

  Scenario Outline: Searches return only the onboardings of the requesting tenant
    When I send a GET request to "?productId=<product>" with tenant header "<tenant>" and token of tenant "<tenant>"
    Then the response status code should be 200
    And the response items count is <count>

    Examples:
      | tenant | product                 | count |
      | PNPG   | prod-tenant-isolation   | 1     |
      | AR     | prod-tenant-isolation   | 0     |
      | AR     | prod-tenant-isolation-ar | 1     |
      | PNPG   | prod-tenant-isolation-ar | 0     |

  Scenario: A tenant cannot update an onboarding of another tenant
    When I send a PUT request to "/5d1f6c7e-3b2a-4e8f-9a10-0c2b3d4e5f60/recipient-code?recipientCode=HACKED" with tenant header "AR" and token of tenant "AR"
    Then the response status code should be 400
    And the stored onboarding "5d1f6c7e-3b2a-4e8f-9a10-0c2b3d4e5f60" still has tenant "PNPG" and recipient code "RC-PNPG"

  Scenario Outline: A request whose tenant header and token tenant differ is rejected
    When I send a GET request to "/<id>" with tenant header "<header>" and token of tenant "<token>"
    Then the response status code should be 401

    Examples:
      | id                                   | header | token |
      | 5d1f6c7e-3b2a-4e8f-9a10-0c2b3d4e5f60 | PNPG   | AR    |
      | 89ad7142-24bb-48ad-8504-9c9231137e85 | AR     | PNPG  |

  Scenario: A tenant not served by the deployment is rejected
    When I send a GET request to "/89ad7142-24bb-48ad-8504-9c9231137e85" with tenant header "XX" and token of tenant "AR"
    Then the response status code should be 400

  Scenario: A request without tenant header does not fall back to the default tenant
    When I send a GET request to "/5d1f6c7e-3b2a-4e8f-9a10-0c2b3d4e5f60" with tenant header "none" and token of tenant "none"
    Then the response status code should be 401

  Scenario: An unauthenticated request is rejected for every tenant
    When I send a GET request to "/89ad7142-24bb-48ad-8504-9c9231137e85" with tenant header "AR" and token of tenant "none"
    Then the response status code should be 401

  Scenario Outline: A request without tenant header is never served through the default tenant
    When I send a GET request to "/<id>" with tenant header "none" and token of tenant "<token>"
    Then the response status code should be <status>

    Examples:
      | id                                   | token | status |
      | 5d1f6c7e-3b2a-4e8f-9a10-0c2b3d4e5f60 | PNPG  | 400    |
      | 5d1f6c7e-3b2a-4e8f-9a10-0c2b3d4e5f60 | AR    | 400    |

  Scenario Outline: Both tenants use the same product-ms endpoint with their own tenant header
    When I request product "prod-io" for tenant "<tenant>"
    Then the response status code should be 200
    And the response should have field "tenantId" with value "<tenant>"
    And the product-ms calls of tenant "<tenant>" were sent to host "<host>"

    Examples:
      | tenant | host           |
      | AR     | localhost:1080 |
      | PNPG   | localhost:1080 |
