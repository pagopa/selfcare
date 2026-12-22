package it.pagopa.selfcare.product.mapper;

import it.pagopa.selfcare.product.model.DelegationRule;
import it.pagopa.selfcare.product.model.Product;
import it.pagopa.selfcare.product.model.dto.request.ProductCreateRequest;
import it.pagopa.selfcare.product.model.dto.request.ProductPatchRequest;
import it.pagopa.selfcare.product.model.enums.DelegationType;
import it.pagopa.selfcare.product.model.enums.InstitutionType;
import it.pagopa.selfcare.product.model.enums.ProductStatus;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class ProductMapperRequestTest {

  private final ProductMapperRequest productMapperRequest = new ProductMapperRequestImpl();

  @Test
  public void toProductTest() {
    // given
    ProductCreateRequest productCreateRequest =
        ProductCreateRequest.builder().productId("prod-test").build();

    // when
    Product product = productMapperRequest.toProduct(productCreateRequest);

    // then
    Assertions.assertNotNull(product);
    Assertions.assertEquals(productCreateRequest.getProductId(), product.getProductId());
  }

  @Test
  public void toCloneObjectTest() {
    // given
    Product postProduct = Product.builder().productId("prod-update").build();

    // when
    Product preProduct =
        Product.builder().productId("prod-base").status(ProductStatus.TESTING).build();
    preProduct = productMapperRequest.cloneObject(preProduct, postProduct);

    // then
    Assertions.assertNotNull(preProduct);
    Assertions.assertNotEquals("prod-base", preProduct.getProductId());
    Assertions.assertNull(preProduct.getStatus());
  }

  @Test
  public void delegationRulesAreCreatedAndReplacedByPatch() {
    DelegationRule pt =
        DelegationRule.builder()
            .delegationType(DelegationType.PT)
            .fromInstitutionTypes(List.of(InstitutionType.PA))
            .toInstitutionTypes(List.of(InstitutionType.PT))
            .build();
    DelegationRule membership =
        DelegationRule.builder()
            .delegationType(DelegationType.MEMBERSHIP)
            .fromInstitutionTypes(List.of(InstitutionType.PSP))
            .build();

    Product product =
        productMapperRequest.toProduct(
            ProductCreateRequest.builder()
                .productId("prod-test")
                .delegationRules(List.of(pt))
                .build());
    Assertions.assertEquals(List.of(pt), product.getDelegationRules());

    productMapperRequest.toPatch(ProductPatchRequest.builder().title("title").build(), product);
    Assertions.assertEquals(List.of(pt), product.getDelegationRules());

    productMapperRequest.toPatch(
        ProductPatchRequest.builder().delegationRules(List.of(membership)).build(), product);
    Assertions.assertEquals(List.of(membership), product.getDelegationRules());
  }
}
