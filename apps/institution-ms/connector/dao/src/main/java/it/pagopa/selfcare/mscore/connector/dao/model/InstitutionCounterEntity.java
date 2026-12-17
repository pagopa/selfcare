package it.pagopa.selfcare.mscore.connector.dao.model;

import lombok.Data;
import lombok.experimental.FieldNameConstants;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("InstitutionCounters")
@FieldNameConstants(asEnum = true)
public class InstitutionCounterEntity {

    public static final String ID_SEQ_COUNTER_ID = "idSeq";

    @Id
    private String id;
    private String tenantId;
    private Long value;

}
