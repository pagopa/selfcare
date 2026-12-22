package it.pagopa.selfcare.product.conf;

import static org.bson.codecs.configuration.CodecRegistries.fromProviders;
import static org.bson.codecs.configuration.CodecRegistries.fromRegistries;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mongodb.MongoClientSettings;
import com.mongodb.client.model.changestream.ChangeStreamDocument;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.product.model.DelegationRule;
import it.pagopa.selfcare.product.model.Product;
import it.pagopa.selfcare.product.model.enums.InstitutionType;
import jakarta.inject.Inject;
import java.util.List;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonDocumentReader;
import org.bson.BsonDocumentWriter;
import org.bson.BsonObjectId;
import org.bson.BsonString;
import org.bson.BsonValue;
import org.bson.codecs.DecoderContext;
import org.bson.codecs.EncoderContext;
import org.bson.codecs.configuration.CodecRegistry;
import org.bson.codecs.pojo.PojoCodecProvider;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;

@QuarkusTest
class ProductCodecProviderTest {

  @Inject ProductCodecProvider provider;

  @Test
  void decodesChangeEventsWithObjectIdsAndStringIds() {
    ObjectId objectId = new ObjectId();
    assertEquals(objectId.toHexString(), decodeEvent(new BsonObjectId(objectId)).getId());
    assertEquals("legacy-string-id", decodeEvent(new BsonString("legacy-string-id")).getId());
  }

  @Test
  void stillEncodesProductIdAsString() {
    BsonDocument bson = new BsonDocument();
    registry()
        .get(Product.class)
        .encode(
            new BsonDocumentWriter(bson),
            Product.builder().id("existing-id").build(),
            EncoderContext.builder().build());
    assertEquals("existing-id", bson.getString("_id").getValue());
  }

  @Test
  void decodesNestedCompatibleInstitutionTypes() {
    BsonDocument bson =
        new BsonDocument("_id", new BsonString("id"))
            .append(
                "compatibleInstitutionTypes",
                new BsonArray(
                    List.of(
                        new BsonArray(List.of(new BsonString("PA"), new BsonString("TSP"))),
                        new BsonArray(List.of(new BsonString("GSP"))))));

    Product product =
        registry()
            .get(Product.class)
            .decode(new BsonDocumentReader(bson), DecoderContext.builder().build());

    assertEquals(
        List.of(List.of(InstitutionType.PA, InstitutionType.TSP), List.of(InstitutionType.GSP)),
        product.getCompatibleInstitutionTypes());
  }

  @Test
  void decodesDelegationRules() {
    BsonDocument bson =
        new BsonDocument("_id", new BsonString("id"))
            .append(
                "delegationRules",
                new BsonArray(
                    List.of(
                        new BsonDocument("delegationType", new BsonString("MEMBERSHIP"))
                            .append(
                                "fromInstitutionTypes",
                                new BsonArray(List.of(new BsonString("PSP"))))
                            .append(
                                "toInstitutionTypes",
                                new BsonArray(
                                    List.of(new BsonString("PSP"), new BsonString("TSP")))))));

    Product product =
        registry()
            .get(Product.class)
            .decode(new BsonDocumentReader(bson), DecoderContext.builder().build());

    assertEquals(
        List.of(
            DelegationRule.builder()
                .delegationType("MEMBERSHIP")
                .fromInstitutionTypes(List.of(InstitutionType.PSP))
                .toInstitutionTypes(List.of(InstitutionType.PSP, InstitutionType.TSP))
                .build()),
        product.getDelegationRules());
  }

  private Product decodeEvent(BsonValue id) {
    BsonDocument payload =
        new BsonDocument("operationType", new BsonString("insert"))
            .append("fullDocument", new BsonDocument("_id", id));
    return ChangeStreamDocument.createCodec(Product.class, registry())
        .decode(new BsonDocumentReader(payload), DecoderContext.builder().build())
        .getFullDocument();
  }

  private CodecRegistry registry() {
    return fromRegistries(
        fromProviders(provider),
        MongoClientSettings.getDefaultCodecRegistry(),
        fromProviders(PojoCodecProvider.builder().automatic(true).build()));
  }
}
