Feature: Build and publish CRM contract delegations from SC-Delegations deliveries

  Scenario: Publish only after both contracts have been associated
    Given active contracts exist for "owner", "member" and "recipient"
    When the webhook delivers "MEMBERSHIP" from "owner" to "member"
    Then the response status is 200
    And one delegation is stored
    And no CRM notification was published
    When the webhook delivers "RECIPIENT" from "owner" to "recipient"
    Then the response status is 200
    And one delegation is stored
    And the complete delegation is published to Event Hub and the webhook

  Scenario Outline: A deletion clears only its destination in MongoDB without publishing
    Given active contracts exist for "owner", "member" and "recipient"
    When the webhook delivers "MEMBERSHIP" from "owner" to "member"
    Then the response status is 200
    When the webhook delivers "RECIPIENT" from "owner" to "recipient"
    Then the response status is 200
    And the complete delegation is published to Event Hub and the webhook
    When the webhook delivers a "DELETED" event for "<type>" from "owner" to "<destination>"
    Then the response status is 200
    And one delegation is stored
    And MongoDB stores "<slot>" as deleted without a destination and preserves "<otherSlot>" with contract "<otherContract>"
    And no additional CRM notification was published

    Examples:
      | type       | destination | slot       | otherSlot  | otherContract      |
      | MEMBERSHIP | member      | membership | recipient  | contract-recipient |
      | RECIPIENT  | recipient   | recipient  | membership | contract-member    |

  Scenario: An unrelated delegation has no side effects
    When the webhook delivers "OTHER" from "owner" to "member"
    Then the response status is 204
    And no delegation is stored
    And no CRM notification was published

  Scenario: A missing PSP contract does not create a partial delegation
    Given active contracts exist for "owner", "member" and "recipient"
    And no onboarding exists for "unknown"
    When the webhook delivers "MEMBERSHIP" from "owner" to "unknown"
    Then the response status is 404
    And no delegation is stored
    And no CRM notification was published
