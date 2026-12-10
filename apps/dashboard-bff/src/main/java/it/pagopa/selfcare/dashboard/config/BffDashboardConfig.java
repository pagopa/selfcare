package it.pagopa.selfcare.dashboard.config;

import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import it.pagopa.selfcare.commons.tenant.storage.TenantBlobClientProvider;
import it.pagopa.selfcare.product.service.ProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@RequiredArgsConstructor
public class BffDashboardConfig {

    private final DashboardConfig config;

    @Bean
    public ProductService productService(TenantBlobClientProvider blobClientProvider,
                                         TenantRegistry tenantRegistry,
                                         TenantContext tenantContext) {
        return new TenantProductCatalogService(
                blobClientProvider, tenantRegistry, tenantContext, config.getBlobStorage().getFilepathProduct());
    }

}
