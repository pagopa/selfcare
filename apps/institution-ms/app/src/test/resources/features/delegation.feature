@FeatureDelegation
Feature: Delegation

# POST /delegations

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Successfully create delegation
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-io" and isTest "true", "false"
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 201
    And The response body contains:
      | institutionId       | 123                   |
      | institutionName     | From Institution      |
      | institutionRootName | From Root Institution |
      | type                | AOO                   |
      | productId           | prod-io               |
      | brokerId            | 456                   |
      | brokerName          | To Institution        |
      | status              | ACTIVE                |
      | institutionType     | PT                    |
      | brokerType          | PT                    |
    And The response body contains field "id"
    And The response body contains field "createdAt"
    And The response body doesn't contain field "updatedAt"
    And The response body contains field "isTest"
    And The delegation flag returned for institution "123" is false
    And The delegation flag returned for institution "456" is true
    And The delegation flag stored on db for institution "456" is true
    And The delegation from institution "123" to institution "456" for product "prod-io" was saved to db successfully

  Scenario: Institution (FROM) not found while creating delegation
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "from": "123",
          "to": "fc5466e5-df00-4800-9ad5-aa2e7d9344f9",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 404
    And The response body contains:
      | status | 404                                                                                 |
      | detail | Cannot find Institution using institutionId 123 and externalInstitutionId UNDEFINED |

  Scenario: Institution (TO) not found while creating delegation
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "from": "fc5466e5-df00-4800-9ad5-aa2e7d9344f9",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 404
    And The response body contains:
      | status | 404                                                                                 |
      | detail | Cannot find Institution using institutionId 456 and externalInstitutionId UNDEFINED |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Conflict while creating delegation
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pagopa" and isTest "true", "false"
    And A mock delegation with id "123456" of type EA with productId "prod-pagopa" for institution with id "123" and "456" with status ACTIVE
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-pagopa",
          "type": "EA",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 409
    And The response body contains:
      | status | 409                                                                   |
      | detail | Delegation with parameters [from, to, productId, type] already exists |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Successfully create delegation with institution types allowed by the product delegation rules
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "test-product2" and isTest "false", "false"
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "test-product2",
          "type": "EA",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 201
    And The response body contains:
      | institutionId   | 123           |
      | brokerId        | 456           |
      | type            | EA            |
      | productId       | test-product2 |
      | status          | ACTIVE        |
      | institutionType | PT            |
      | brokerType      | PT            |

  @RemovePairOfMockInstitutionAfterScenario
  Scenario: Institution type not allowed by the product delegation rules while creating delegation
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "test-product2" and isTest "false", "false"
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "test-product2",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 400
    And The response body contains:
      | status | 400                                                                                                       |
      | detail | Institution types [from: PT, to: PT] are not allowed for delegations of type AOO on product test-product2 |

  @RemovePairOfMockInstitutionAfterScenario
  Scenario: Product not found while creating delegation
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-io" and isTest "false", "false"
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-not-in-catalog",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 400
    And The response body contains:
      | status | 400                                                             |
      | detail | Cannot create delegation: product prod-not-in-catalog not found |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Reactivate a deleted delegation with updated institution names
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pagopa" and isTest "true", "false"
    And A mock delegation with id "123456" of type EA with productId "prod-pagopa" for institution with id "123" and "456" with status DELETED
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "Updated From Institution",
          "institutionToName": "Updated To Institution",
          "productId": "prod-pagopa",
          "type": "EA",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 201
    And The response body contains:
      | id                  | 123456                   |
      | institutionId       | 123                      |
      | institutionName     | Updated From Institution |
      | institutionRootName | From Root Institution    |
      | type                | EA                       |
      | productId           | prod-pagopa              |
      | brokerId            | 456                      |
      | brokerName          | Updated To Institution   |
      | status              | ACTIVE                   |
    And The response body contains field "isTest"
    And The delegation flag returned for institution "123" is false
    And The delegation flag returned for institution "456" is true
    And The delegation from institution "123" to institution "456" for product "prod-pagopa" was saved to db successfully

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Successfully enable only the deleted delegation with the requested type while creating delegation
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pagopa" and isTest "true", "false"
    And A mock delegation with id "123456" of type EA with productId "prod-pagopa" for institution with id "123" and "456" with status DELETED
    And A mock delegation with id "654321" of type AOO with productId "prod-pagopa" for institution with id "123" and "456" with status DELETED
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-pagopa",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 201
    And The response body contains:
      | id        | 654321      |
      | type      | AOO         |
      | productId | prod-pagopa |
      | status    | ACTIVE      |
    And The delegation with id "654321" is in state ACTIVE and closedAt is null on db
    And The delegation with id "123456" is in state DELETED and closedAt is not null on db

  Scenario: Bad request while creating delegation with missing from field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "from": "",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  Scenario: Bad request while creating delegation with missing to field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "from": "123",
          "to": "",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  Scenario: Bad request while creating delegation with missing institutionFromName field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  Scenario: Bad request while creating delegation with missing institutionToName field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "",
          "productId": "prod-io",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  Scenario: Bad request while creating delegation with missing productId field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "",
          "type": "AOO",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  Scenario: Bad request while creating delegation with missing type field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "institutionFromRootName": "From Root Institution"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario Outline: Successfully create a <type> delegation hidden from the read APIs and counted
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pn" and isTest "false", "false"
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-pn",
          "type": "<type>"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 201
    And The response body contains:
      | institutionId   | 123              |
      | institutionName | From Institution |
      | type            | <type>           |
      | productId       | prod-pn          |
      | brokerId        | 456              |
      | brokerName      | To Institution   |
      | status          | ACTIVE           |
    And The response body contains field "id"
    And The delegation flag returned for institution "456" is false
    And The delegation from institution "123" to institution "456" for product "prod-pn" was saved to db successfully
    Given User login with username "j.doe" and password "test"
    And The following query params:
      | institutionId | 123 |
    When I send a GET request to "/delegations"
    Then The status code is 200
    And The response body contains the list "" of size 0
    Given User login with username "j.doe" and password "test"
    And The following query params:
      | institutionId | 123 |
    When I send a GET request to "/v2/delegations"
    Then The status code is 200
    And The response body contains the list "delegations" of size 0
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | 123 |
    And The following query params:
      | productId | prod-pn |
    When I send a GET request to "/delegations/delegates/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 0
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | 456 |
    And The following query params:
      | productId | prod-pn |
    When I send a GET request to "/delegations/delegators/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 0
    Given User login with username "j.doe" and password "test"
    And The following query params:
      | fromDate  | 2026-01-01T00:00:00Z |
      | toDate    | 2099-12-31T23:59:59Z |
      | productId | prod-pn              |
    When I send a GET request to "/delegations/count"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].productId | prod-pn |
      | [0].count     | 1       |

    Examples:
      | type       |
      | MEMBERSHIP |
      | RECIPIENT  |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  @RemoveCreatedDelegationsAfterScenario
  Scenario Outline: Conflict while creating a <type> delegation when the delegator has an active one towards another institution
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pn" and isTest "false", "false"
    And The following mock delegations exist:
      | id          | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId | type   | status |
      | del-another | 2026-08-01T10:00:00Z | 123  | 789 | 112233      | 778899    | PT       | PT     | prod-pn   | <type> | ACTIVE |
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-pn",
          "type": "<type>"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 409
    And The response body contains:
      | status | 409                                                                                                     |
      | detail | An active delegation with parameters [from, productId, type] already exists towards another institution |
    And There is no delegation from institution "123" to institution "456" on db

    Examples:
      | type       |
      | MEMBERSHIP |
      | RECIPIENT  |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  @RemoveCreatedDelegationsAfterScenario
  Scenario: Successfully create a MEMBERSHIP delegation when the other delegations of the delegator are deleted or have another type or product
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pn" and isTest "false", "false"
    And The following mock delegations exist:
      | id             | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId | type       | status  |
      | del-deleted    | 2026-08-01T10:00:00Z | 123  | 789 | 112233      | 778899    | PT       | PT     | prod-pn   | MEMBERSHIP | DELETED |
      | del-recipient  | 2026-08-02T10:00:00Z | 123  | 789 | 112233      | 778899    | PT       | PT     | prod-pn   | RECIPIENT  | ACTIVE  |
      | del-other-prod | 2026-08-03T10:00:00Z | 123  | 789 | 112233      | 778899    | PT       | PT     | prod-io   | MEMBERSHIP | ACTIVE  |
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-pn",
          "type": "MEMBERSHIP"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 201
    And The response body contains:
      | type      | MEMBERSHIP |
      | productId | prod-pn    |
      | brokerId  | 456        |
      | status    | ACTIVE     |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  @RemoveCreatedDelegationsAfterScenario
  Scenario Outline: Successfully create a <type> delegation when the delegator has an active one towards another institution
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pn" and isTest "false", "false"
    And The following mock delegations exist:
      | id          | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId | type   | status |
      | del-another | 2026-08-01T10:00:00Z | 123  | 789 | 112233      | 778899    | PT       | PT     | prod-pn   | <type> | ACTIVE |
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-pn",
          "type": "<type>"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 201
    And The response body contains:
      | type      | <type>  |
      | productId | prod-pn |
      | brokerId  | 456     |
      | status    | ACTIVE  |

    Examples:
      | type |
      | AOO  |
      | EA   |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Conflict while creating a MEMBERSHIP delegation that already exists
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pn" and isTest "false", "false"
    And A mock delegation with id "123456" of type MEMBERSHIP with productId "prod-pn" for institution with id "123" and "456" with status ACTIVE
    And The following request body:
      """
        {
          "from": "123",
          "to": "456",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-pn",
          "type": "MEMBERSHIP"
        }
      """
    When I send a POST request to "/delegations"
    Then The status code is 409
    And The response body contains:
      | status | 409                                                                   |
      | detail | Delegation with parameters [from, to, productId, type] already exists |

# POST /delegations/from-taxcode

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Successfully create delegation from taxcode
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "S1","S2" with an onboarding on product "prod-io" and isTest "true", "false"
    And The following request body:
      """
        {
          "fromTaxCode": "112233",
          "toTaxCode": "445566",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO",
          "fromSubunitCode": "S1",
          "toSubunitCode": "S2"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 201
    And The response body contains:
      | institutionId   | 123              |
      | institutionName | From Institution |
      | type            | AOO              |
      | productId       | prod-io          |
      | brokerId        | 456              |
      | brokerName      | To Institution   |
      | status          | ACTIVE           |
    And The response body contains field "id"
    And The response body contains field "createdAt"
    And The response body doesn't contain field "updatedAt"
    And The response body contains field "isTest"
    And The delegation flag returned for institution "123" is false
    And The delegation flag returned for institution "456" is true
    And The delegation from institution "123" to institution "456" for product "prod-io" was saved to db successfully

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Successfully create delegation from fiscal codes
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "97a511a7-2acc-47b9-afed-2f3c65753b4a","35a78332-d038-4bfa-8e85-2cba7f6b7bf7" with subunitCode "S1","S2" with an onboarding on product "prod-io" and isTest "true", "false"
    And The following request body:
      """
        {
          "fromTaxCode": "PRVTNT80A41H401T",
          "toTaxCode": "BLBRKY67C30H501B",
          "institutionFromName": "PRV CF 1",
          "institutionToName": "PRV CF 2",
          "productId": "prod-io",
          "type": "PT",
          "fromSubunitCode": "S1",
          "toSubunitCode": "S2"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 201
    And The response body contains:
      | institutionId   | 123              |
      | institutionName | PRV CF 1         |
      | type            | PT               |
      | productId       | prod-io          |
      | brokerId        | 456              |
      | brokerName      | PRV CF 2         |
      | status          | ACTIVE           |
    And The response body contains field "id"
    And The response body contains field "createdAt"
    And The response body doesn't contain field "updatedAt"
    And The response body contains field "isTest"
    And The delegation flag returned for institution "123" is false
    And The delegation flag returned for institution "456" is true
    And The delegation from institution "123" to institution "456" for product "prod-io" was saved to db successfully

  Scenario: Institution (fromTaxCode) not found while creating delegation from taxcode
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "fromTaxCode": "123",
          "toTaxCode": "94076720658",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 404
    And The response body contains:
      | status | 404                                                                        |
      | detail | Cannot find Institution using taxCode fc5466e5-df00-4800-9ad5-aa2e7d9344f9 |

  Scenario: Institution (toTaxCode) not found while creating delegation from taxcode
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "fromTaxCode": "94076720658",
          "toTaxCode": "123",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 404
    And The response body contains:
      | status | 404                                        |
      | detail | Cannot find Institution using taxCode 123 |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Conflict while creating delegation from taxcode
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "S1","S2" with an onboarding on product "prod-pagopa" and isTest "true", "false"
    And A mock delegation with id "123456" of type EA with productId "prod-pagopa" for institution with id "123" and "456" with status ACTIVE
    And The following request body:
      """
        {
          "fromTaxCode": "112233",
          "toTaxCode": "445566",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-pagopa",
          "type": "EA",
          "fromSubunitCode": "S1",
          "toSubunitCode": "S2"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 409
    And The response body contains:
      | status | 409                                                                   |
      | detail | Delegation with parameters [from, to, productId, type] already exists |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Reactivate a deleted delegation with updated institution names by tax code
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "S1","S2" with an onboarding on product "prod-pagopa" and isTest "true", "false"
    And A mock delegation with id "123456" of type EA with productId "prod-pagopa" for institution with id "123" and "456" with status DELETED
    And The following request body:
      """
        {
          "fromTaxCode": "112233",
          "toTaxCode": "445566",
          "institutionFromName": "Updated From Institution",
          "institutionToName": "Updated To Institution",
          "productId": "prod-pagopa",
          "type": "EA",
          "fromSubunitCode": "S1",
          "toSubunitCode": "S2"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 201
    And The response body contains:
      | id                  | 123456                   |
      | institutionId       | 123                      |
      | institutionName     | Updated From Institution |
      | institutionRootName | From Root Institution    |
      | type                | EA                       |
      | productId           | prod-pagopa              |
      | brokerId            | 456                      |
      | brokerName          | Updated To Institution   |
      | status              | ACTIVE                   |
    And The response body contains field "isTest"
    And The delegation flag returned for institution "123" is false
    And The delegation flag returned for institution "456" is true
    And The delegation from institution "123" to institution "456" for product "prod-pagopa" was saved to db successfully

  Scenario: Bad request while creating delegation from taxcode with missing fromTaxCode field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "toTaxCode": "445566",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  Scenario: Bad request while creating delegation from taxcode with missing toTaxCode field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "fromTaxCode": "112233",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  Scenario: Bad request while creating delegation from taxcode with missing institutionFromName field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "fromTaxCode": "112233",
          "toTaxCode": "445566",
          "institutionToName": "To Institution",
          "productId": "prod-io",
          "type": "AOO"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  Scenario: Bad request while creating delegation from taxcode with missing institutionToName field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "fromTaxCode": "112233",
          "toTaxCode": "445566",
          "institutionFromName": "From Institution",
          "productId": "prod-io",
          "type": "AOO"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  Scenario: Bad request while creating delegation from taxcode with missing productId field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "fromTaxCode": "112233",
          "toTaxCode": "445566",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "type": "AOO"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  Scenario: Bad request while creating delegation from taxcode with missing type field
    Given User login with username "j.doe" and password "test"
    And The following request body:
      """
        {
          "fromTaxCode": "112233",
          "toTaxCode": "445566",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-io"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 400
    And The response body contains:
      | status | 400              |
      | detail | INVALID ARGUMENT |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario Outline: Successfully create a <type> delegation from taxcode
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "S1","S2" with an onboarding on product "prod-pn" and isTest "false", "false"
    And The following request body:
      """
        {
          "fromTaxCode": "112233",
          "toTaxCode": "445566",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-pn",
          "type": "<type>",
          "fromSubunitCode": "S1",
          "toSubunitCode": "S2"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 201
    And The response body contains:
      | institutionId | 123     |
      | type          | <type>  |
      | productId     | prod-pn |
      | brokerId      | 456     |
      | status        | ACTIVE  |
    And The response body contains field "id"
    And The delegation flag returned for institution "456" is false
    And The delegation from institution "123" to institution "456" for product "prod-pn" was saved to db successfully

    Examples:
      | type       |
      | MEMBERSHIP |
      | RECIPIENT  |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  @RemoveCreatedDelegationsAfterScenario
  Scenario: Conflict while creating a RECIPIENT delegation from taxcode when the delegator has an active one towards another institution
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "S1","S2" with an onboarding on product "prod-pn" and isTest "false", "false"
    And The following mock delegations exist:
      | id          | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId | type      | status |
      | del-another | 2026-08-01T10:00:00Z | 123  | 789 | 112233      | 778899    | PT       | PT     | prod-pn   | RECIPIENT | ACTIVE |
    And The following request body:
      """
        {
          "fromTaxCode": "112233",
          "toTaxCode": "445566",
          "institutionFromName": "From Institution",
          "institutionToName": "To Institution",
          "productId": "prod-pn",
          "type": "RECIPIENT",
          "fromSubunitCode": "S1",
          "toSubunitCode": "S2"
        }
      """
    When I send a POST request to "/delegations/from-taxcode"
    Then The status code is 409
    And The response body contains:
      | status | 409                                                                                                     |
      | detail | An active delegation with parameters [from, productId, type] already exists towards another institution |
    And There is no delegation from institution "123" to institution "456" on db

# GET /delegations

  Scenario: Successfully get delegations with institutionId,brokerId,productId,search
    Given User login with username "j.doe" and password "test"
    And The following query params:
      | institutionId | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
      | brokerId      | c18d0cd5-e8a5-4f40-894b-f1f4252e1294 |
      | productId     | prod-io                              |
      | search        | Comune di Assisi                     |
    When I send a GET request to "/delegations"
    Then The status code is 200
    And The response body contains the list "" of size 2
    And The response body contains at path "" the following list of objects in any order:
      | id                                   | institutionId                        | institutionName  | institutionRootName | type | productId | taxCode     | institutionType | brokerId                             | brokerTaxCode | brokerType | brokerName           | status |
      | 88d04946-1b34-482c-8218-fda002b163cf | bf4dcdb6-f223-4996-bfbc-326b119dd101 | Comune di Assisi |                     | EA   | prod-io   | 00313820540 | PA              | c18d0cd5-e8a5-4f40-894b-f1f4252e1294 | 12399999890   | PT         | NTT Data             | ACTIVE |
      | 65a4c351-339b-44a2-bb74-cc650ba2413a | bf4dcdb6-f223-4996-bfbc-326b119dd101 | Comune di Assisi |                     | PT   | prod-io   | 00313820540 | PA              | c18d0cd5-e8a5-4f40-894b-f1f4252e1294 | 12399999890   | PT         | test pt senza geotax | ACTIVE |

  Scenario: Successfully get delegations with institutionId,order and pagination
    Given User login with username "j.doe" and password "test"
    And The following query params:
      | institutionId | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
      | order         | DESC                                 |
      | page          | 1                                    |
      | size          | 10                                   |
    When I send a GET request to "/delegations"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains at path "" the following list of objects in any order:
      | institutionId                        | institutionName  | status |
      | bf4dcdb6-f223-4996-bfbc-326b119dd101 | Comune di Assisi | ACTIVE |

  Scenario: Not found delegations
    Given User login with username "j.doe" and password "test"
    And The following query params:
      | institutionId | 123 |
    When I send a GET request to "/delegations"
    Then The status code is 200
    And The response body contains the list "" of size 0

  Scenario: Invalid request while getting delegations without institutionId and brokerId
    Given User login with username "j.doe" and password "test"
    When I send a GET request to "/delegations"
    Then The status code is 400
    And The response body contains:
      | status | 400                                          |
      | detail | institutionId or brokerId must not be null!! |

  @RemoveCreatedDelegationsAfterScenario
  Scenario: Get delegations returns only PT, AOO and EA delegations
    Given User login with username "j.doe" and password "test"
    And The following mock delegations exist:
      | id         | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId   | type       | status |
      | del-pt     | 2026-08-01T10:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-pagopa | PT         | ACTIVE |
      | del-member | 2026-08-02T10:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-pagopa | MEMBERSHIP | ACTIVE |
      | del-recip  | 2026-08-03T10:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-pagopa | RECIPIENT  | ACTIVE |
    And The following query params:
      | institutionId | 123 |
    When I send a GET request to "/delegations"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].id   | del-pt |
      | [0].type | PT     |

# DELETE /delegations/{delegationId}

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Successfully delete delegation by id
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "S1","S2" with an onboarding on product "prod-pagopa" and isTest "true", "false"
    And A mock delegation with id "123456" of type EA with productId "prod-pagopa" for institution with id "123" and "456" with status ACTIVE
    And The following path params:
      | delegationId | 123456 |
    When I send a DELETE request to "/delegations/{delegationId}"
    Then The status code is 204
    And The delegation flag returned for institution "123" is false
    And The delegation flag returned for institution "456" is false
    And The delegation flag stored on db for institution "456" is false
    And The delegation with id "123456" is in state DELETED and closedAt is not null on db

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationAfterScenario
  Scenario: Successfully delete a MEMBERSHIP delegation by id
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pn" and isTest "false", "false"
    And A mock delegation with id "123456" of type MEMBERSHIP with productId "prod-pn" for institution with id "123" and "456" with status ACTIVE
    And The following path params:
      | delegationId | 123456 |
    When I send a DELETE request to "/delegations/{delegationId}"
    Then The status code is 204
    And The delegation with id "123456" is in state DELETED and closedAt is not null on db

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationsAfterScenario
  Scenario: The delegation flag returned ignores MEMBERSHIP delegations while the stored one keeps the previous logic
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pagopa" and isTest "false", "false"
    And The institution "456" has the delegation flag set to true on db
    And The following mock delegations exist:
      | id         | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId   | type       | status |
      | del-ea     | 2026-08-01T10:00:00Z | 123  | 456 | 112233      | 445566    | PT       | PT     | prod-pagopa | EA         | ACTIVE |
      | del-member | 2026-08-02T10:00:00Z | 123  | 456 | 112233      | 445566    | PT       | PT     | prod-pagopa | MEMBERSHIP | ACTIVE |
    And The following path params:
      | delegationId | del-ea |
    When I send a DELETE request to "/delegations/{delegationId}"
    Then The status code is 204
    And The delegation flag stored on db for institution "456" is true
    And The delegation flag returned for institution "456" is false

  @RemovePairOfMockInstitutionAfterScenario
  Scenario: Not found delegationId while deleting delegation
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "S1","S2" with an onboarding on product "prod-io" and isTest "true", "false"
    And The following path params:
      | delegationId | 123456 |
    When I send a DELETE request to "/delegations/{delegationId}"
    Then The status code is 500
    And The response body contains:
      | status | 500                             |
      | detail | Error while deleting delegation |

  @RemoveCreatedDelegationAfterScenario
  Scenario: Not found institutions while deleting delegation
    Given User login with username "j.doe" and password "test"
    And A mock delegation with id "123456" without real institutions
    And The following path params:
      | delegationId | 123456 |
    When I send a DELETE request to "/delegations/{delegationId}"
    Then The status code is 204
    And The delegation with id "123456" is in state DELETED and closedAt is not null on db

# Institution delegation flag

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationsAfterScenario
  Scenario: The delegation flag ignores MEMBERSHIP, RECIPIENT and deleted delegations and the value stored on db
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pagopa" and isTest "false", "false"
    And The institution "456" has the delegation flag set to true on db
    And The following mock delegations exist:
      | id         | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId   | type       | status  |
      | del-member | 2026-08-01T10:00:00Z | 123  | 456 | 112233      | 445566    | PT       | PT     | prod-pagopa | MEMBERSHIP | ACTIVE  |
      | del-recip  | 2026-08-02T10:00:00Z | 123  | 456 | 112233      | 445566    | PT       | PT     | prod-pagopa | RECIPIENT  | ACTIVE  |
      | del-ea     | 2026-08-03T10:00:00Z | 123  | 456 | 112233      | 445566    | PT       | PT     | prod-pagopa | EA         | DELETED |
    Then The delegation flag returned for institution "456" is false
    And The delegation flag returned for institution "123" is false

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationsAfterScenario
  Scenario Outline: The delegation flag is true only for the delegate of an active <type> delegation
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pagopa" and isTest "false", "false"
    And The following mock delegations exist:
      | id         | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId   | type   | status |
      | del-legacy | 2026-08-01T10:00:00Z | 123  | 456 | 112233      | 445566    | PT       | PT     | prod-pagopa | <type> | ACTIVE |
    Then The delegation flag returned for institution "456" is true
    And The delegation flag returned for institution "123" is false

    Examples:
      | type |
      | PT   |
      | AOO  |
      | EA   |

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationsAfterScenario
  Scenario: The delegation flag is computed for every institution of the lists
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pagopa" and isTest "false", "false"
    And The following mock delegations exist:
      | id     | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId   | type | status |
      | del-pt | 2026-08-01T10:00:00Z | 123  | 456 | 112233      | 445566    | PT       | PT     | prod-pagopa | PT   | ACTIVE |
    And The following query params:
      | ids | 123 |
      | ids | 456 |
    When I send a GET request to "/external/institutions"
    Then The status code is 200
    And The response body contains at path "" the following list of objects in any order:
      | id  | delegation |
      | 123 | false      |
      | 456 | true       |
    Given User login with username "j.doe" and password "test"
    And The following query params:
      | taxCode        | 445566 |
      | enableSubunits | true   |
    When I send a GET request to "/institutions"
    Then The status code is 200
    And The response body contains the list "institutions" of size 1
    And The response body contains:
      | institutions[0].id         | 456  |
      | institutions[0].delegation | true |
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | 123 |
    And The following query params:
      | productId | prod-pagopa |
    When I send a GET request to "/delegations/delegates/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].institution.id         | 456  |
      | [0].institution.delegation | true |
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | 456 |
    And The following query params:
      | productId | prod-pagopa |
    When I send a GET request to "/delegations/delegators/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].institution.id         | 123   |
      | [0].institution.delegation | false |

# GET /delegations/delegators/{institutionId}

  Scenario: Successfully get delegators
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | cdaa3a10-8e4e-46ae-a365-c31a3f22b267 |
    And The following query params:
      | productId | prod-io |
      | type      | EA      |
    When I send a GET request to "/delegations/delegators/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].id                          | 1717503095166                        |
      | [0].delegationId                | 31d012c6-e7cf-4900-a243-b72bf416c522 |
      | [0].delegationType              | EA                                   |
      | [0].delegationProductId         | prod-io                              |
      | [0].institution.id              | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
      | [0].institution.digitalAddress  | test@test.com                        |
      | [0].institution.description     | Comune di Assisi                     |
      | [0].institution.institutionType | PSP                                  |
      | [0].institution.origin          | testorigin                           |
      | [0].institution.originId        | testoriginid                         |

  Scenario: Successfully get delegators with cursor
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | cdaa3a10-8e4e-46ae-a365-c31a3f22b267 |
    And The following query params:
      | productId | prod-io |
      | size      | 1       |
    When I send a GET request to "/delegations/delegators/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].id                          | 0                                    |
      | [0].delegationId                | 3501880e-1a64-46b1-b9a0-be05d35bb391 |
      | [0].delegationType              | PT                                   |
      | [0].delegationProductId         | prod-io                              |
      | [0].institution.id              | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
      | [0].institution.digitalAddress  | test@test.com                        |
      | [0].institution.description     | Comune di Assisi                     |
      | [0].institution.institutionType | PSP                                  |
      | [0].institution.origin          | testorigin                           |
      | [0].institution.originId        | testoriginid                         |
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | cdaa3a10-8e4e-46ae-a365-c31a3f22b267 |
    And The following query params:
      | productId | prod-io |
      | size      | 1       |
      | cursor    | 0       |
    When I send a GET request to "/delegations/delegators/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].id                          | 1717503095166                        |
      | [0].delegationId                | 31d012c6-e7cf-4900-a243-b72bf416c522 |
      | [0].delegationType              | EA                                   |
      | [0].delegationProductId         | prod-io                              |
      | [0].institution.id              | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
      | [0].institution.digitalAddress  | test@test.com                        |
      | [0].institution.description     | Comune di Assisi                     |
      | [0].institution.institutionType | PSP                                  |
      | [0].institution.origin          | testorigin                           |
      | [0].institution.originId        | testoriginid                         |
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | cdaa3a10-8e4e-46ae-a365-c31a3f22b267 |
    And The following query params:
      | productId | prod-io             |
      | size      | 1                   |
      | cursor    | 1717503095166       |
    When I send a GET request to "/delegations/delegators/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 0

  Scenario: Successfully get delegators with fiscal code
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | 0c6d2a5e-9c42-4b2f-9c3f-94c5cb2b6d1a |
    And The following query params:
      | productId | prod-io |
      | size      | 1       |
    When I send a GET request to "/delegations/delegators/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].id                          | 1735127539474                        |
      | [0].delegationId                | 204c18ce-310f-454e-ae0e-7e87c019ba5c |
      | [0].delegationType              | PT                                   |
      | [0].delegationProductId         | prod-io                              |
      | [0].institution.id              | c7a9a8e2-36e3-4ad5-9e63-6d482b74d1d7 |
      | [0].institution.digitalAddress  | test@test.com                        |
      | [0].institution.description     | Privato CF 1                         |
      | [0].institution.institutionType | PRV_PF                               |
      | [0].institution.origin          | IPA                                  |
      | [0].institution.originId        | isticom                              |
      | [0].institution.taxCode         | PRVTNT80A41H401T                     |

  Scenario: Bad request while getting delegators with invalid type
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | cdaa3a10-8e4e-46ae-a365-c31a3f22b267 |
    And The following query params:
      | productId | prod-io |
      | type      | X       |
    When I send a GET request to "/delegations/delegators/{institutionId}"
    Then The status code is 400

  Scenario: Bad request while getting delegators with invalid size
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | cdaa3a10-8e4e-46ae-a365-c31a3f22b267 |
    And The following query params:
      | productId | prod-io |
      | size      | 0       |
    When I send a GET request to "/delegations/delegators/{institutionId}"
    Then The status code is 400
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | cdaa3a10-8e4e-46ae-a365-c31a3f22b267 |
    And The following query params:
      | productId | prod-io |
      | size      | 101     |
    When I send a GET request to "/delegations/delegators/{institutionId}"
    Then The status code is 400

# GET /delegations/delegates/{institutionId}

  Scenario: Successfully get delegates
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
    And The following query params:
      | productId | prod-pagopa |
      | type      | EA          |
    When I send a GET request to "/delegations/delegates/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].id                          | 1717498895289                        |
      | [0].delegationId                | 8db995b0-2087-4cfa-b5df-851aadc0247e |
      | [0].delegationType              | EA                                   |
      | [0].delegationProductId         | prod-pagopa                          |
      | [0].institution.id              | c18d0cd5-e8a5-4f40-894b-f1f4252e1294 |
      | [0].institution.digitalAddress  | test@test.com                        |
      | [0].institution.description     | NTT Data                             |
      | [0].institution.institutionType | PT                                   |
      | [0].institution.origin          | IPA                                  |
      | [0].institution.originId        | isticom                              |

  Scenario: Successfully get delegates with fiscal code
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | c7a9a8e2-36e3-4ad5-9e63-6d482b74d1d7 |
    And The following query params:
      | productId | prod-io |
      | size      | 1       |
    When I send a GET request to "/delegations/delegates/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].id                          | 1735127539474                        |
      | [0].delegationId                | 204c18ce-310f-454e-ae0e-7e87c019ba5c |
      | [0].delegationType              | PT                                   |
      | [0].delegationProductId         | prod-io                              |
      | [0].institution.id              | 0c6d2a5e-9c42-4b2f-9c3f-94c5cb2b6d1a |
      | [0].institution.digitalAddress  | test@test.com                        |
      | [0].institution.description     | Privato CF 2                         |
      | [0].institution.institutionType | PRV_PF                               |
      | [0].institution.origin          | IPA                                  |
      | [0].institution.originId        | isticom                              |
      | [0].institution.taxCode         | blbrki80A41H401T                     |

  Scenario: Successfully get delegates with cursor
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
    And The following query params:
      | productId | prod-pagopa |
      | size      | 1           |
    When I send a GET request to "/delegations/delegates/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].id                          | 1717498895289                        |
      | [0].delegationId                | 8db995b0-2087-4cfa-b5df-851aadc0247e |
      | [0].delegationType              | EA                                   |
      | [0].delegationProductId         | prod-pagopa                          |
      | [0].institution.id              | c18d0cd5-e8a5-4f40-894b-f1f4252e1294 |
      | [0].institution.digitalAddress  | test@test.com                        |
      | [0].institution.description     | NTT Data                             |
      | [0].institution.institutionType | PT                                   |
      | [0].institution.origin          | IPA                                  |
      | [0].institution.originId        | isticom                              |
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
    And The following query params:
      | productId | prod-pagopa   |
      | cursor    | 1717498895289 |
    When I send a GET request to "/delegations/delegates/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 0

  Scenario: Bad request while getting delegates with invalid type
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
    And The following query params:
      | productId | prod-pagopa |
      | type      | X           |
    When I send a GET request to "/delegations/delegates/{institutionId}"
    Then The status code is 400

  Scenario: Bad request while getting delegates with invalid size
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
    And The following query params:
      | productId | prod-pagopa |
      | size      | 0           |
    When I send a GET request to "/delegations/delegates/{institutionId}"
    Then The status code is 400
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | bf4dcdb6-f223-4996-bfbc-326b119dd101 |
    And The following query params:
      | productId | prod-pagopa |
      | size      | 101         |
    When I send a GET request to "/delegations/delegates/{institutionId}"
    Then The status code is 400

  @RemovePairOfMockInstitutionAfterScenario
  @RemoveCreatedDelegationsAfterScenario
  Scenario Outline: Get <endpoint> returns only PT, AOO and EA delegations
    Given User login with username "j.doe" and password "test"
    And A pair of mock institutions with id "123","456" and taxcode "112233","445566" with subunitCode "","" with an onboarding on product "prod-pagopa" and isTest "false", "false"
    And The following mock delegations exist:
      | id         | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId   | type       | status |
      | del-pt     | 2026-08-01T10:00:00Z | 123  | 456 | 112233      | 445566    | PT       | PT     | prod-pagopa | PT         | ACTIVE |
      | del-member | 2026-08-02T10:00:00Z | 123  | 456 | 112233      | 445566    | PT       | PT     | prod-pagopa | MEMBERSHIP | ACTIVE |
      | del-recip  | 2026-08-03T10:00:00Z | 123  | 456 | 112233      | 445566    | PT       | PT     | prod-pagopa | RECIPIENT  | ACTIVE |
    And The following path params:
      | institutionId | <institutionId> |
    And The following query params:
      | productId | prod-pagopa |
    When I send a GET request to "/delegations/<endpoint>/{institutionId}"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].delegationId   | del-pt |
      | [0].delegationType | PT     |

    Examples:
      | endpoint   | institutionId |
      | delegators | 456           |
      | delegates  | 123           |

  Scenario Outline: Bad request while getting <endpoint> with a type not exposed by the API
    Given User login with username "j.doe" and password "test"
    And The following path params:
      | institutionId | 123 |
    And The following query params:
      | productId | prod-pagopa |
      | type      | <type>      |
    When I send a GET request to "/delegations/<endpoint>/{institutionId}"
    Then The status code is 400

    Examples:
      | endpoint   | type       |
      | delegators | MEMBERSHIP |
      | delegates  | RECIPIENT  |

  # GET /delegations/count

  @RemoveCreatedDelegationsAfterScenario
  Scenario: Successfully get delegations count with from, to and productId
    Given User login with username "j.doe" and password "test"
    And The following mock delegations exist:
      | id      | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId   | type | status |
      | del-001 | 2026-08-01T10:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-pagopa | EA   | ACTIVE |
      | del-002 | 2026-08-03T10:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-pagopa | PT   | ACTIVE |
      | del-003 | 2026-08-01T10:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-io     | PT   | ACTIVE |
    And The following query params:
      | fromDate  | 2026-07-30T10:00:00Z |
      | toDate    | 2026-08-02T10:00:00Z |
      | productId | prod-pagopa          |
    When I send a GET request to "/delegations/count"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].productId | prod-pagopa |
      | [0].count     | 1           |

  @RemoveCreatedDelegationsAfterScenario
  Scenario: Successfully get delegations count without productId filter
    Given User login with username "j.doe" and password "test"
    And The following mock delegations exist:
      | id      | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId   | type | status |
      | del-001 | 2026-08-01T10:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-pagopa | EA   | ACTIVE |
      | del-002 | 2026-08-05T10:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-io     | PT   | ACTIVE |
      | del-003 | 2026-08-07T10:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-pagopa | EA   | ACTIVE |
    And The following query params:
      | fromDate | 2026-08-03T10:00:00Z |
      | toDate   | 2026-08-08T10:00:00Z |
    When I send a GET request to "/delegations/count"
    Then The status code is 200
    And The response body contains the list "" of size 2
    And The response body contains at path "" the following list of objects in any order:
      | productId   |
      | prod-io     |
      | prod-pagopa |
    And The response body contains:
      | [0].count     | 1      |
      | [1].count     | 1      |

  @RemoveCreatedDelegationsAfterScenario
  Scenario: Get delegations count counts every delegation type
    Given User login with username "j.doe" and password "test"
    And The following mock delegations exist:
      | id         | createdAt            | from | to  | fromTaxCode | toTaxCode | fromType | toType | productId   | type       | status |
      | del-pt     | 2026-08-01T10:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-pagopa | PT         | ACTIVE |
      | del-member | 2026-08-01T11:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-pagopa | MEMBERSHIP | ACTIVE |
      | del-recip  | 2026-08-01T12:00:00Z | 123  | 456 | 112233      | 445566    | PA       | PT     | prod-pagopa | RECIPIENT  | ACTIVE |
    And The following query params:
      | fromDate  | 2026-07-30T10:00:00Z |
      | toDate    | 2026-08-02T10:00:00Z |
      | productId | prod-pagopa          |
    When I send a GET request to "/delegations/count"
    Then The status code is 200
    And The response body contains the list "" of size 1
    And The response body contains:
      | [0].productId | prod-pagopa |
      | [0].count     | 3           |

  Scenario: Successfully get zero delegations count when no delegation exists
    Given User login with username "j.doe" and password "test"
    And The following query params:
      | fromDate | 2026-08-03T10:00:00Z |
      | toDate   | 2026-08-06T10:00:00Z |
    When I send a GET request to "/delegations/count"
    Then The status code is 200
    And The response body contains the list "" of size 0

  Scenario: Bad request while getting delegations count without fromDate
    Given User login with username "j.doe" and password "test"
    And The following query params:
      | toDate   | 2026-08-06T10:00:00Z |
    When I send a GET request to "/delegations/count"
    Then The status code is 400
    And The response body contains:
      | status | 400 |

  Scenario: Bad request while getting delegations count without toDate
    Given User login with username "j.doe" and password "test"
    And The following query params:
      | fromDate | 2026-08-03T10:00:00Z |
    When I send a GET request to "/delegations/count"
    Then The status code is 400
    And The response body contains:
      | status | 400 |
