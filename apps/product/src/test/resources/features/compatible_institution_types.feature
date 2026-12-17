Feature: Compatible institution type matrix validation

  Scenario: POST /product accepts compatible types with contracts and role mappings
    Given User login with username "j.doe" and password "test"
    And The following request body:
    """
    {
      "tenantId": "AR",
      "productId": "prod-matrix-valid",
      "status": "ACTIVE",
      "compatibleInstitutionTypes": [["PSP", "TSP"]],
      "contracts": [
        {
          "onboardingType": "INSTITUTION",
          "enabled": true,
          "institutionType": "PSP",
          "contractType": "CONTRACT",
          "path": "contracts/rtp/psp.html",
          "version": "1"
        },
        {
          "onboardingType": "INSTITUTION",
          "enabled": true,
          "institutionType": "TSP",
          "contractType": "CONTRACT",
          "path": "contracts/rtp/tsp.html",
          "version": "1"
        }
      ],
      "roleMappings": [
        {
          "role": "MANAGER",
          "institutionType": "PSP",
          "phasesAdditionAllowed": ["onboarding"],
          "backOfficeRoles": [{"code": "admin-psp", "label": "Administrator"}]
        },
        {
          "role": "MANAGER",
          "institutionType": "TSP",
          "phasesAdditionAllowed": ["onboarding"],
          "backOfficeRoles": [{"code": "admin-tsp", "label": "Administrator"}]
        }
      ]
    }
    """
    And The following query params:
      | createdBy | user-test |
    When I send a POST request to "/product"
    Then The status code is 201
    And The response body contains:
      | productId | prod-matrix-valid |
    When I send a GET request to "/product/prod-matrix-valid"
    Then The status code is 200
    And The response body contains:
      | compatibleInstitutionTypes[0][0] | PSP |
      | compatibleInstitutionTypes[0][1] | TSP |

  Scenario Outline: POST /product rejects an invalid compatible institution type matrix
    Given User login with username "j.doe" and password "test"
    And The following request body:
    """
    {
      "tenantId": "AR",
      "productId": "<productId>",
      "status": "ACTIVE",
      "compatibleInstitutionTypes": <groups>,
      "contracts": <contracts>,
      "roleMappings": <roleMappings>
    }
    """
    And The following query params:
      | createdBy | user-test |
    When I send a POST request to "/product"
    Then The status code is 400
    And The response body contains the string "<message>"

    Examples:
      | productId                 | groups                                      | contracts                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  | roleMappings                                                                                                                                                                                                                                                                                                         | message                                                       |
      | prod-matrix-too-small     | [["PSP"]]                                   | [{"onboardingType":"INSTITUTION","enabled":true,"institutionType":"PSP","contractType":"CONTRACT","path":"contracts/rtp/psp.html","version":"1"}]                                                                                                                                                                                                                                                                                                                  | [{"role":"MANAGER","institutionType":"PSP","phasesAdditionAllowed":["onboarding"],"backOfficeRoles":[]}]                                                                                                                                                   | at least 2 types                                              |
      | prod-matrix-duplicate-type| [["PSP","PSP"]]                             | [{"onboardingType":"INSTITUTION","enabled":true,"institutionType":"PSP","contractType":"CONTRACT","path":"contracts/rtp/psp.html","version":"1"}]                                                                                                                                                                                                                                                                                                                  | [{"role":"MANAGER","institutionType":"PSP","phasesAdditionAllowed":["onboarding"],"backOfficeRoles":[]}]                                                                                                                                                   | duplicated types                                              |
      | prod-matrix-default       | [["PSP","DEFAULT"]]                         | [{"onboardingType":"INSTITUTION","enabled":true,"institutionType":"PSP","contractType":"CONTRACT","path":"contracts/rtp/psp.html","version":"1"}]                                                                                                                                                                                                                                                                                                                  | [{"role":"MANAGER","institutionType":"PSP","phasesAdditionAllowed":["onboarding"],"backOfficeRoles":[]}]                                                                                                                                                   | DEFAULT institution type                                      |
      | prod-matrix-duplicate     | [["PSP","TSP"],["TSP","PSP"]]               | [{"onboardingType":"INSTITUTION","enabled":true,"institutionType":"PSP","contractType":"CONTRACT","path":"contracts/rtp/psp.html","version":"1"},{"onboardingType":"INSTITUTION","enabled":true,"institutionType":"TSP","contractType":"CONTRACT","path":"contracts/rtp/tsp.html","version":"1"}]                                                                 | [{"role":"MANAGER","institutionType":"PSP","phasesAdditionAllowed":["onboarding"],"backOfficeRoles":[]},{"role":"MANAGER","institutionType":"TSP","phasesAdditionAllowed":["onboarding"],"backOfficeRoles":[]}] | is duplicated                                                 |
      | prod-matrix-no-contract    | [["PSP","TSP"]]                             | [{"onboardingType":"INSTITUTION","enabled":true,"institutionType":"PSP","contractType":"CONTRACT","path":"contracts/rtp/psp.html","version":"1"}]                                                                                                                                                                                                                                                                                                                  | [{"role":"MANAGER","institutionType":"PSP","phasesAdditionAllowed":["onboarding"],"backOfficeRoles":[]},{"role":"MANAGER","institutionType":"TSP","phasesAdditionAllowed":["onboarding"],"backOfficeRoles":[]}] | TSP has no enabled CONTRACT                                   |
      | prod-matrix-no-role       | [["PSP","TSP"]]                             | [{"onboardingType":"INSTITUTION","enabled":true,"institutionType":"PSP","contractType":"CONTRACT","path":"contracts/rtp/psp.html","version":"1"},{"onboardingType":"INSTITUTION","enabled":true,"institutionType":"TSP","contractType":"CONTRACT","path":"contracts/rtp/tsp.html","version":"1"}]                                                                 | [{"role":"MANAGER","institutionType":"PSP","phasesAdditionAllowed":["onboarding"],"backOfficeRoles":[]}]                                                                                                                                                   | TSP has no roleMappings                                        |
