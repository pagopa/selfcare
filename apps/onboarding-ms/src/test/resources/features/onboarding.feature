@Onboarding
Feature: Onboarding collection

  Scenario: Successfully update recipient code by onboarding id
    Given I have an onboarding record with onboardingId "89ad7142-24bb-48ad-8504-9c9231137e85" the current recipient code is "RC001"
    When I send a PUT request to "/{onboardingId}/recipient-code" with "89ad7142-24bb-48ad-8504-9c9231137e85" and "RC001"
    Then the response status code should be 204

  Scenario: Can't update recipient code with invalid onboardingId
    Given I have an onboarding record with onboardingId "89ad7142-24bb-48ad-8504-9c9231137e90" the current recipient code is "RC001"
    When I send a PUT request to "/{onboardingId}/recipient-code" with "89ad7142-24bb-48ad-8504-9c9231137e90" and "RC001"
    Then the response status code should be 400

  Scenario: Can't perform onboarding request for an empty object
    Given I have an empty request object
    When I send a POST request to "/pa" with empty body
    Then the response status code should be 400

  Scenario: Can't perform onboarding request for an invalid object
    Given I have a request object named "invalid_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "institutionData is required"

  Scenario: Can't perform onboarding request with missing origin and originId
    Given I have a request object named "empty_origin_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "origin is required"
    And the response should contain the text "originId is required"

  Scenario: Can't perform onboarding request with missing digitalAddress attribute
    Given I have a request object named "empty_pec_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "digitalAddress is required"

  Scenario: Successfully store onboarding in status REQUEST
    Given I have a request object named "success_pa_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"

  Scenario: Can't perform onboarding when manager and delegate identify the same user for a product that does not allow it
    Given I have a request object named "same_user_manager_delegate_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "Manager and delegate (or two delegates) identify the same user"

  Scenario: Can't perform onboarding with parent not completed
    Given I have a request object named "invalid_child_product_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "Parent product prod-io not onboarded for institution having externalId 83001010616"

  Scenario: Can't perform onboarding for the same product, taxCode and workflowType
    Given I have a request object named "duplicated_onboarding_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 409

  Scenario: Can't perform onboarding for prod-io-premium with not allowed pricingPlan
    Given I have a request object named "invalid_io_premium_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "onboarding pricing plan for io-premium is not allowed"

  Scenario: Can't perform onboarding for GSP without additional information
    Given I have a request object named "invalid_gsp_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "Additional Information is required when institutionType is GSP and productId is pagopa"

  Scenario: Successfully perform onboarding for GSP with additional information
    Given I have a request object named "success_gsp_ipa_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 200

  Scenario: Can't perform onboarding for GSP without note field
    Given I have a request object named "invalid_gsp_note_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "Other Note is required when other boolean are false"

  Scenario: Can't perform onboarding request for invalid digitalAddress (different from IPA registry one)
    Given I have a request object named "invalid_proxy_pec_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "Field digitalAddress or description are not valid"

  Scenario: Can't perform onboarding request for invalid recipient code (different from IPA registry one)
    Given I have a request object named "invalid_proxy_recipient_code_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 404
    And the response should contain the text "UO UFO5PP not found"

  Scenario: Successfully perform onboarding request for AOO
    Given I have a request object named "success_aoo_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"

  Scenario: Successfully perform onboarding request for UO
    Given I have a request object named "success_uo_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"

  Scenario: Can't perform onboarding request for UO with invalid recipientCode
    Given I have a request object named "invalid_recipient_code_uo_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "Field digitalAddress or description are not valid for institution with taxCode=83001010616 and subunitCode=UF9UPF"

  Scenario: Can't perform onboarding request for UO with denied billing
    Given I have a request object named "invalid_billing_uo_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response should contain the text "Field digitalAddress or description are not valid for institution with taxCode=83001010616 and subunitCode=RSRFHL"

  Scenario: Successfully store onboarding in status REQUESTING when required-documents flag is enabled
    Given I have a request object named "success_gsp_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUESTING"
    And the response should have field "workflowType" with value "FOR_APPROVE"

  Scenario: Can't perform onboarding request with institutionType not allowed for origin SELC
    Given I have a request object named "invalid_gsp_selc_request"
    When I send a POST request to "" with this request
    Then the response status code should be 400
    And the response body should not be empty
    And the response should contain the text "InstitutionType 'PA' is not allowed for origin 'SELC'"

  Scenario: Successfully store onboarding in status REQUEST
    Given I have a request object named "success_con_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "FOR_APPROVE"

  Scenario: Reject incomplete geographic data before standard onboarding side effects
    Given I have a request object named "missing_istat_code_request"
    When I send a POST request to "" with this request
    Then the response status code should be 400
    And the response should contain the text "Missing required institution fields: istatCode"

  Scenario: Successfully store onboarding in status REQUEST
    Given I have a request object named "success_rec_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "FOR_APPROVE"

  Scenario: Successfully store onboarding with countersignature workflow
    Given I have a request object named "success_pa_countersign_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "CONTRACT_WITH_COUNTERSIGNATURE"

  Scenario: Can't perform onboarding request for institutionType not allowed by product
    Given I have a request object named "invalid_institution_type_not_allowed_request"
    When I send a POST request to "" with this request
    Then the response status code should be 400
    And the response body should not be empty
    And the response should contain the text "institution with institution type PRV and origin SELC is not allowed to onboard product prod-pagopa"

  #Scenario: Successfully store onboarding in status PENDING
   # Given I have a request object named "success_pg_request"
   # When I send a POST request for PNPG to "/pg/completion" with this request
   # Then the response status code should be 200
   # And the response body should not be empty
   # And the response should have field "status" with value "PENDING"

  Scenario: Can't perform onboarding request for PG cause institution is not into registry
    Given I have a request object named "institution_not_into_registry_request"
    When I send a POST request for PNPG to "/pg/completion" with this request
    Then the response status code should be 400
    And the response body should not be empty
    And the response should contain the text "Institution with taxCode 27937810870 is not into registry"

  Scenario: Can't perform onboarding request for PG with invalid institution request
    Given I have a request object named "invalid_tax_code_pg_request"
    When I send a POST request for PNPG to "/pg/completion" with this request
    Then the response status code should be 400
    And the response body should not be empty
    And the response should contain the text "taxCode is required"

  Scenario: Can't perform onboarding request for PG with invalid institution request
    Given I have a request object named "invalid_user_pg_request"
    When I send a POST request for PNPG to "/pg/completion" with this request
    Then the response status code should be 400
    And the response body should not be empty
    And the response should contain the text "at least one user is required"

  Scenario: Can't perform onboarding request for PG with invalid institution request
    Given I have a request object named "invalid_product_pg_request"
    When I send a POST request for PNPG to "/pg/completion" with this request
    Then the response status code should be 400
    And the response body should not be empty
    And the response should contain the text "productId is required"

  Scenario: Can't perform onboarding request for PG with invalid institution request
    Given I have a request object named "invalid_origin_pg_request"
    When I send a POST request for PNPG to "/pg/completion" with this request
    Then the response status code should be 400
    And the response body should not be empty
    #And the response should contain the text "non deve essere null"

  #Scenario: Can't perform onboarding request for PG with invalid institution request
  #  Given I have a request object named "invalid_digital_address_pg_request"
  #  When I send a POST request for PNPG to "/pg/completion" with this request
  #  Then the response status code should be 400
  #  And the response body should not be empty
    #And the response should contain the text "non deve essere null"

  Scenario: Successfully store onboarding for SA in status REQUEST
    Given I have a request object named "success_sa_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "CONTRACT_REGISTRATION"

  Scenario: Can't perform onboarding request for AS with invalid originId
    Given I have a request object named "invalid_origin_as_request"
    When I send a POST request to "" with this request
    Then the response status code should be 404
    And the response should contain the text "Insurance A113P not found"

  Scenario: Can't perform onboarding request for SA with invalid digitalAddress
    Given I have a request object named "invalid_sa_request"
    When I send a POST request to "" with this request
    Then the response status code should be 400
    And the response should contain the text "Field digitalAddress or description are not valid"

  Scenario: Successfully store onboarding for foreing SA in status REQUEST
    Given I have a request object named "success_foreign_as_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "CONTRACT_REGISTRATION"

  Scenario: Successfully store onboarding for foreing AS in status REQUEST
    Given I have a request object named "success_as_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "CONTRACT_REGISTRATION"

  Scenario: Can't perform onboarding request for SA with invalid originId
    Given I have a request object named "invalid_origin_sa_request"
    When I send a POST request to "" with this request
    Then the response status code should be 404
    And the response should contain the text "Station 02130120745 not found"

  Scenario: Can't perform onboarding request for AS with invalid digitalAddress
    Given I have a request object named "invalid_as_request"
    When I send a POST request to "" with this request
    Then the response status code should be 400
    And the response should contain the text "Field digitalAddress or description are not valid"

  Scenario: Can't perform self-service onboarding for GPU when the pair is reserved to managed flows
    Given I have a request object named "success_gpu_request"
    When I send a POST request to "" with this request
    Then the response status code should be 400
    And the response body should not be empty
    And the response should contain the text "institution with institution type GPU and origin SELC can onboard product prod-pagopa only through the flows managed by PagoPA"

  Scenario: Successfully complete onboarding for GPU through a managed flow
    Given I have a request object named "success_gpu_completion_request"
    When I send a POST request to "/completion" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "workflowType" with value "CONFIRMATION"

  Scenario: Can't perform onboarding request when no workflow is configured for the pair
    Given I have a request object named "invalid_gpu_no_workflow_request"
    When I send a POST request to "" with this request
    Then the response status code should be 400
    And the response body should not be empty
    And the response should contain the text "No workflow configured for product prod-io, institutionType GPU, origin SELC"

  Scenario: Can't perform onboarding request with institutionType SA and origin IPA
    Given I have a request object named "invalid_sa_ipa_request"
    When I send a POST request to "" with this request
    Then the response status code should be 400
    And the response body should not be empty
    And the response should contain the text "InstitutionType 'SA' is not allowed for origin 'IPA'. Allowed institution types: [GSP, PA, SCEC]"

  #Scenario: Can't perform onboarding request for UO Aggregate
   # Given I have a request object named "invalid_aggregate_pa_request"
   # When I send a POST request to "/pa/aggregation" with this request
   # Then the response status code should be 400
   # And the response body should not be empty
   # And the response should contain the text "Field digitalAddress or description are not valid for institution with taxCode=83001010616 and subunitCode=RSRFHL"

  #Scenario: Successfully store onboarding in status REQUEST
   # Given I have a request object named "success_aggregation_pa_request"
   # When I send a POST request to "/pa/aggregation" with this request
   # Then the response status code should be 200
   # And the response body should not be empty
   # And the response should have field "status" with value "REQUEST"
   # And the response should have field "workflowType" with value "CONTRACT_REGISTRATION_AGGREGATOR"

  Scenario: Successfully store onboarding in status REQUEST
    Given I have a request object named "success_aggregation_gpu_request"
    When I send a POST request to "/aggregation/completion" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "CONFIRMATION_AGGREGATOR"

  Scenario: Successfully store onboarding for PSP in status REQUEST
    Given I have a request object named "success_psp_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "FOR_APPROVE"

  Scenario: Successfully onboard TSP through the generic SELC flow
    Given I have a request object named "success_tsp_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the response should have field "institution.institutionType" with value "TSP"
    And the response should have field "institution.origin" with value "SELC"
    And the response should have field "users[0].productRole" with value "admin-tsp"

  Scenario: TSP onboarding requires a recipient code when the product requires it
    Given I have a request object named "missing_recipient_tsp_request"
    When I send a POST request to "" with this request
    Then the response status code should be 400
    And the response should contain the text "Recipient code is required for productId=prod-rtp"

  Scenario: PSP and TSP onboardings coexist for the same institution and product
    Given I have a request object named "coexistence_psp_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200
    Given the "PSP" onboarding for product "prod-rtp" and tax code "12345678903" is marked completed
    Given I have a request object named "coexistence_tsp_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    Given the "TSP" onboarding for product "prod-rtp" and tax code "12345678903" is marked completed
    Given I have a request object named "coexistence_tsp_request"
    When I send a POST request to "" with this request
    Then the response status code should be 409

  Scenario: TSP then PSP onboardings coexist for the same institution and product
    Given I have a request object named "tsp_first_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    Given the "TSP" onboarding for product "prod-rtp" and tax code "12345678904" is marked completed
    Given I have a request object named "psp_after_tsp_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200

  Scenario: A pending PSP onboarding does not block a TSP onboarding
    Given I have a request object named "psp_pending_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200
    Given I have a request object named "tsp_after_pending_psp_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the "PSP" onboarding for product "prod-rtp" and tax code "12345678905" remains in status "REQUEST"

  Scenario: Can't perform a second PSP onboarding when one is already completed
    Given I have a request object named "psp_duplicate_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200
    Given the "PSP" onboarding for product "prod-rtp" and tax code "12345678906" is marked completed
    Given I have a request object named "psp_duplicate_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 409

  Scenario: A completed PSP onboarding blocks a duplicate on a product without a compatibility matrix
    Given I have a request object named "psp_without_matrix_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200
    Given the "PSP" onboarding for product "prod-pagopa" and tax code "12345678907" is marked completed
    Given I have a request object named "psp_without_matrix_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 409

  Scenario: HEAD verify allows TSP when PSP is already onboarded on a compatible product
    Given I have a request object named "verify_psp_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200
    Given the "PSP" onboarding for product "prod-rtp" and tax code "12345678908" is marked completed
    When I send a HEAD request to verify product "prod-rtp" for tax code "12345678908" and institution type "TSP"
    Then the response status code should be 404

  Scenario: HEAD verify blocks the same institution type and preserves no-type behavior
    Given I have a request object named "verify_psp_same_type_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200
    Given the "PSP" onboarding for product "prod-rtp" and tax code "12345678909" is marked completed
    When I send a HEAD request to verify product "prod-rtp" for tax code "12345678909" and institution type "PSP"
    Then the response status code should be 204
    When I send a HEAD request to verify product "prod-rtp" for tax code "12345678909" and institution type "NONE"
    Then the response status code should be 204

  Scenario: HEAD verify blocks both types after PSP and TSP are onboarded
    Given I have a request object named "verify_both_psp_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200
    Given the "PSP" onboarding for product "prod-rtp" and tax code "12345678910" is marked completed
    Given I have a request object named "verify_both_tsp_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    Given the "TSP" onboarding for product "prod-rtp" and tax code "12345678910" is marked completed
    When I send a HEAD request to verify product "prod-rtp" for tax code "12345678910" and institution type "PSP"
    Then the response status code should be 204
    When I send a HEAD request to verify product "prod-rtp" for tax code "12345678910" and institution type "TSP"
    Then the response status code should be 204

  Scenario: HEAD verify keeps legacy behavior for products without a compatibility matrix
    Given I have a request object named "verify_psp_without_matrix_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200
    Given the "PSP" onboarding for product "prod-pagopa" and tax code "12345678911" is marked completed
    When I send a HEAD request to verify product "prod-pagopa" for tax code "12345678911" and institution type "TSP"
    Then the response status code should be 204

  Scenario: HEAD verify blocks the same institution type even when the origin differs
    Given I have a request object named "verify_psp_cross_origin_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 200
    Given the "PSP" onboarding for product "prod-rtp" and tax code "12345678913" is marked completed
    When I send a HEAD request to verify product "prod-rtp" for tax code "12345678913" and institution type "PSP" with origin "PDND_INFOCAMERE"
    Then the response status code should be 204
    When I send a HEAD request to verify product "prod-rtp" for tax code "12345678913" and institution type "TSP" with origin "PDND_INFOCAMERE"
    Then the response status code should be 404

  Scenario: HEAD verify rejects a request without tax code when the origin requires it
    When I send a HEAD request to verify product "prod-rtp" for tax code " " and institution type "PSP" with origin "PDND_INFOCAMERE"
    Then the response status code should be 400

  Scenario: HEAD verify rejects an invalid institution type
    When I send a HEAD request to verify product "prod-rtp" for tax code "12345678912" and institution type "UNKNOWN"
    Then the response status code should be 400

  Scenario: Can't perform onboarding request for PSP with missing pspData
    Given I have a request object named "invalid_psp_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 400
    And the response should contain the text "Field 'pspData' is required for PSP institution onboarding"

  Scenario: Can't perform onboarding prod-dashboard-psp with parent not completed
    Given I have a request object named "invalid_child_dashboard_psp_request"
    When I send a POST request for PSP to "/psp" with this request
    Then the response status code should be 400
    And the response should contain the text "Parent product prod-pagopa not onboarded for institution having externalId 12312312341"

  Scenario: Can't perform onboarding import PSP with missing contract data
    Given I have a request object named "invalid_import_psp_request"
    When I send a POST request for import PSP to "/psp/import" with this request
    Then the response status code should be 400

  Scenario: Successfully store onboarding for import PSP in status REQUEST
    Given I have a request object named "success_import_psp_request"
    When I send a POST request for import PSP to "/psp/import" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "PENDING"
    And the response should have field "workflowType" with value "IMPORT"

  Scenario: Successfully store onboarding for PT in status REQUEST
    Given I have a request object named "success_pt_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "FOR_APPROVE_PT"

  Scenario: Can't perform onboarding request for PT with product not delegable
    Given I have a request object named "invalid_pt_request"
    When I send a POST request to "" with this request
    Then the response status code should be 400
    And the response should contain the text "Institution with external id '83001010616' is not allowed to onboard 'prod-io' product because it is not delegable"

  Scenario: Can't perform onboarding users request with missing product
    Given I have a request object named "invalid_empty_product_request"
    When I send a POST request for user to "/users" with this request
    Then the response status code should be 400
    And the response should contain the text "productId is required"

  Scenario: Can't perform onboarding users request with missing origin
    Given I have a request object named "invalid_empty_origin_request"
    When I send a POST request for user to "/users" with this request
    Then the response status code should be 400
    And the response should contain the text "origin is required"

  Scenario: Can't perform user request for not existing institution
    Given I have a request object named "invalid_user_request"
    When I send a POST request for user to "/users" with this request
    Then the response status code should be 404
    And the response should contain the text "Onboarding for taxCode 83001010616, origin IPA, originId c_h423, productId prod-io, subunitCode null not found"

  Scenario: Can't perform user request for not existing onboarding
    Given I have a request object named "invalid_missing_onboarding_request"
    When I send a POST request for user to "/users" with this request
    Then the response status code should be 404
    And the response should contain the text "Onboarding for taxCode 00095990644, origin IPA, originId c_a489, productId prod-io, subunitCode null not found"

  Scenario: Successfully store onboarding user in status REQUEST
    Given I have a request object named "success_user_request"
    When I send a POST request for user to "/users" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "USERS"
    And there is a document for onboardings with origin "IPA" originId "c_l186" and workflowType "USERS"

  Scenario: Successfully store contract update onboarding in status REQUEST
    Given I have a request object named "success_contract_update_request"
    When I send a POST request for contract update to "/contract-update" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "CONTRACT_UPDATE"
    And there is a document for onboardings with origin "IPA" originId "c_h282" and workflowType "CONTRACT_UPDATE"

  Scenario: Can't perform contract update when the institution is not flagged for update
    Given I have a request object named "not_required_contract_update_request"
    When I send a POST request for contract update to "/contract-update" with this request
    Then the response status code should be 400
    And the response should contain the text "Contract update not required for onboarding"

  Scenario: Can't perform contract update for not existing onboarding
    Given I have a request object named "missing_onboarding_contract_update_request"
    When I send a POST request for contract update to "/contract-update" with this request
    Then the response status code should be 404
    And the response should contain the text "Onboarding for taxCode 00095990644, origin IPA, originId c_a489, productId prod-io, subunitCode null not found"

  Scenario: Successfully upload signed contract for pending contract update
    When I upload the contract "documents/test.pdf" to "/{onboardingId}/complete" for onboarding "7c4d5f0e-1a2b-4c3d-8e9f-0a1b2c3d4e02"
    Then the response status code should be 204
    And the document-ms contract for onboarding "7c4d5f0e-1a2b-4c3d-8e9f-0a1b2c3d4e02" is signed

  Scenario: Can't upload signed contract for contract update not in PENDING status
    When I upload the contract "documents/test.pdf" to "/{onboardingId}/complete" for onboarding "7c4d5f0e-1a2b-4c3d-8e9f-0a1b2c3d4e03"
    Then the response status code should be 400
    And the response should contain the text "must be in PENDING status but it is in COMPLETED status"

  Scenario: Can't upload signed contract for contract update with missing reference onboarding
    When I upload the contract "documents/test.pdf" to "/{onboardingId}/complete" for onboarding "7c4d5f0e-1a2b-4c3d-8e9f-0a1b2c3d4e04"
    Then the response status code should be 400
    And the response should contain the text "not onboarded or isn't ACTIVE"

  Scenario: Successfully store onboarding for SCP in status REQUEST
    Given I have a request object named "success_scp_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "FOR_APPROVE"

  #Scenario: Can't perform onboarding request for SCP when data into PDND are not equals what we expected
   # Given I have a request object named "invalid_case1_scp_request"
   # When I send a POST request to "" with this request
   # Then the response status code should be 400
   # And the response should contain the text "Field digitalAddress or description are not valid"

  Scenario: Can't perform onboarding request for SCP when taxcode are not into PDND
    Given I have a request object named "invalid_case2_scp_request"
    When I send a POST request to "" with this request
    Then the response status code should be 404
    And the response should contain the text "Institution 153763712211 not found in the registry"

  Scenario: Successfully store onboarding for import PRV in status REQUEST
    Given I have a request object named "success_import_prv_request"
    When I send a POST request for import PRV to "/import" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "PENDING"
    And the response should have field "workflowType" with value "IMPORT"

  Scenario: Can't perform onboarding request with institutionType not allowed for origin IPA
    Given I have a request object named "invalid_institution_type_for_origin_request"
    When I send a POST request to "/pa" with this request
    Then the response status code should be 400
    And the response body should not be empty
    And the response should contain the text "InstitutionType 'PG' is not allowed for origin 'IPA'. Allowed institution types: [GSP, PA, SCEC]"

  Scenario: Successfully store onboarding in status REQUEST with institutionType SCEC
    Given I have a request object named "success_scec_request"
    When I send a POST request to "" with this request
    Then the response status code should be 200
    And the response body should not be empty
    And the response should have field "status" with value "REQUEST"
    And the response should have field "workflowType" with value "CONTRACT_REGISTRATION"
