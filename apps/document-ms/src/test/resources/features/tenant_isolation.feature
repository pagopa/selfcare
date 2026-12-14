Feature: Multitenant isolation between AR and PNPG

  Scenario: AR reads its own document and its own storage
    Given User "j.doe" logs in for tenant "AR"
    When I send a GET request to "/v1/documents/onboarding/shared-onb"
    Then The status code is 200
    And The response body contains:
      | onboardingId | shared-onb |
      | productId    | prod-io    |
    When I send a GET request to "/v1/document-content/shared-onb/contract-signed"
    Then The status code is 200
    And The response header contains:
      | Content-Disposition | attachment;filename=signed_ar.pdf |

  Scenario: PNPG reads its own document and its own storage with the same onboarding id
    Given User "j.doe" logs in for tenant "PNPG"
    When I send a GET request to "/v1/documents/onboarding/shared-onb"
    Then The status code is 200
    And The response body contains:
      | onboardingId | shared-onb |
      | productId    | prod-pn-pg |
    When I send a GET request to "/v1/document-content/shared-onb/contract-signed"
    Then The status code is 200
    And The response header contains:
      | Content-Disposition | attachment;filename=signed_pnpg.pdf |

  Scenario: PNPG does not see documents that only exist for AR
    Given User "j.doe" logs in for tenant "PNPG"
    When I send a GET request to "/v1/documents/onboarding/curr-root-onb"
    Then The status code is 404
    When I send a GET request to "/v1/document-content/curr-root-onb/contract-signed"
    Then The status code is 404
    When I send a GET request to "/v1/documents/curr-root-onb/available-documents"
    Then The status code is 200
    And The response body contains the list "documents" of size 0

  Scenario: AR does not see documents that only exist for PNPG
    Given User "j.doe" logs in for tenant "AR"
    When I send a GET request to "/v1/documents/onboarding/pnpg-only-onb"
    Then The status code is 404
    When I send a GET request to "/v1/document-content/pnpg-only-onb/contract-signed"
    Then The status code is 404

  Scenario: PNPG cannot write on AR documents
    Given User "j.doe" logs in for tenant "PNPG"
    When I send a PUT request to "/v1/documents/curr-activate-update-onb/activate"
    Then The status code is 404

  Scenario: Strict isolation hides records stamped with another tenant even in the tenant database
    Given User "j.doe" logs in for tenant "AR"
    When I send a GET request to "/v1/documents/onboarding/iso-stray-pnpg-onb"
    Then The status code is 404
    Given User "j.doe" logs in for tenant "PNPG"
    When I send a GET request to "/v1/documents/onboarding/iso-stray-ar-onb"
    Then The status code is 404

  Scenario: Strict isolation hides legacy records without tenantId
    Given User "j.doe" logs in for tenant "AR"
    When I send a GET request to "/v1/documents/onboarding/iso-legacy-onb"
    Then The status code is 404

  Scenario: Missing X-Tenant-Id header is rejected without falling back to a default tenant
    Given User "j.doe" logs in with token tenant "AR" and X-Tenant-Id header "none"
    When I send a GET request to "/v1/documents/onboarding/shared-onb"
    Then The status code is 400

  Scenario: Unknown tenant header is rejected
    Given User "j.doe" logs in with token tenant "AR" and X-Tenant-Id header "UNKNOWN"
    When I send a GET request to "/v1/documents/onboarding/shared-onb"
    Then The status code is 400

  Scenario: AR token with PNPG header is rejected
    Given User "j.doe" logs in with token tenant "AR" and X-Tenant-Id header "PNPG"
    When I send a GET request to "/v1/documents/onboarding/shared-onb"
    Then The status code is 401

  Scenario: PNPG token with AR header is rejected
    Given User "j.doe" logs in with token tenant "PNPG" and X-Tenant-Id header "AR"
    When I send a GET request to "/v1/documents/onboarding/shared-onb"
    Then The status code is 401

  Scenario: Token without tenant claim and AR header is rejected
    Given User "j.doe" logs in with token tenant "none" and X-Tenant-Id header "AR"
    When I send a GET request to "/v1/documents/onboarding/shared-onb"
    Then The status code is 401
