package it.pagopa.selfcare.user.util;

import it.pagopa.selfcare.onboarding.common.PartyRole;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class ActionMapRetrieverTest {

    @Test
    void retrieveActionsMap_returnsCorrectActionsMap() {

        ActionMapRetriever actionMapRetriever = new ActionMapRetriever();

        // Then
        assertNotNull(actionMapRetriever.getUserActionsMap());
        assertEquals(5, actionMapRetriever.getUserActionsMap().size());
        assertTrue(actionMapRetriever.getUserActionsMap().containsKey(PartyRole.MANAGER.name()));
        assertTrue(actionMapRetriever.getUserActionsMap().containsKey(PartyRole.DELEGATE.name()));
        assertTrue(actionMapRetriever.getUserActionsMap().containsKey(PartyRole.ADMIN_EA.name()));
        assertTrue(actionMapRetriever.getUserActionsMap().containsKey(PartyRole.SUB_DELEGATE.name()));
        assertTrue(actionMapRetriever.getUserActionsMap().containsKey(PartyRole.OPERATOR.name()));

    }

    @Test
    void retrieveActionsMap_adminEaHasNoViewContractAction() {

        ActionMapRetriever actionMapRetriever = new ActionMapRetriever();

        actionMapRetriever.getUserActionsMap().get(PartyRole.ADMIN_EA.name())
                .forEach((productId, actions) -> assertFalse(actions.contains("Selc:ViewContract"),
                        "ADMIN_EA must not have Selc:ViewContract for " + productId));
    }

    @Test
    void retrieveActionsMap_updateContractOnlyForPagopaAndIoManagerDelegateAndSubDelegate() {

        ActionMapRetriever actionMapRetriever = new ActionMapRetriever();
        Set<String> allowedRoles = Set.of(PartyRole.MANAGER.name(), PartyRole.DELEGATE.name(), PartyRole.SUB_DELEGATE.name());
        Set<String> allowedProducts = Set.of("prod-pagopa", "prod-io");

        actionMapRetriever.getUserActionsMap().forEach((role, productActions) ->
                productActions.forEach((productId, actions) -> {
                    boolean expected = allowedRoles.contains(role) && allowedProducts.contains(productId);
                    assertEquals(expected, actions.contains("Selc:ViewContract"),
                            "Unexpected Selc:ViewContract mapping for role " + role + " and product " + productId);
                    assertEquals(expected, actions.contains("Selc:UpdateContract"),
                            "Unexpected Selc:UpdateContract mapping for role " + role + " and product " + productId);
                }));
    }
}
