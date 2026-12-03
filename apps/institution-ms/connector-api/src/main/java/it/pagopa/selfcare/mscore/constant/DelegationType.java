package it.pagopa.selfcare.mscore.constant;

import java.util.List;

public enum DelegationType {
    PT,
    AOO,
    EA,
    MEMBERSHIP,
    RECIPIENT;

    /**
     * Types returned by the delegation read APIs. MEMBERSHIP and RECIPIENT are excluded
     * so that the current consumers keep receiving only the types they already know.
     */
    public static final List<DelegationType> VISIBLE_TYPES = List.of(PT, AOO, EA);
}
