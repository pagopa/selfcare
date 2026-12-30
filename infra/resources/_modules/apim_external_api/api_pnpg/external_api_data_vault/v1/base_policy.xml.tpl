<policies>
    <inbound>
        <base />
%{ if RATE_LIMIT != null ~}
        <!-- The subscription limit comes first, so that its rejected calls do not consume the shared limit -->
        <rate-limit-by-key calls="${RATE_LIMIT.subscription_calls}" renewal-period="${RATE_LIMIT.renewal_period_seconds}" counter-key="@("data-vault-" + context.Subscription?.Id)" />
        <rate-limit-by-key calls="${RATE_LIMIT.total_calls}" renewal-period="${RATE_LIMIT.renewal_period_seconds}" counter-key="data-vault-global" />
%{ endif ~}
        <!-- The token lasts 30 minutes and is cached for 20, so a cached token is always valid for at least 10 minutes -->
        <cache-lookup-value key="@("data-vault-jwt-${KID}-${JWT_CERTIFICATE_THUMBPRINT}-" + context.Subscription?.Id + "-" + context.Product?.Id + "-" + context.Variables.GetValueOrDefault("tenantId", "${APP_TENANT_ID}"))" variable-name="dataVaultJwt" caching-type="internal" />
        <choose>
            <when condition="@(string.IsNullOrEmpty(context.Variables.GetValueOrDefault("dataVaultJwt", "")))">
                <set-variable name="dataVaultJwt" value="@{
                        // 1) Construct the Base64Url-encoded header
                        var header = new { typ = "JWT", alg = "RS256", kid = "${KID}" };
                        var jwtHeaderBase64UrlEncoded = Convert.ToBase64String(Encoding.UTF8.GetBytes(JsonConvert.SerializeObject(header))).Replace("/", "_").Replace("+", "-"). Replace("=", "");

                        // 2) Construct the Base64Url-encoded payload
                        var iat = new DateTimeOffset(DateTime.Now).ToUnixTimeSeconds();
                        var exp = new DateTimeOffset(DateTime.Now.AddMinutes(30)).ToUnixTimeSeconds();
                        var uid = "pnpg";
                        var aud = "${API_DOMAIN}";
                        var iss = "SPID";
                        var name = "apim";
                        var tenant_id = context.Variables.GetValueOrDefault("tenantId", "${APP_TENANT_ID}");
                        var client_id = "apim";
                        var subscription_id = context.Subscription?.Id;
                        var product_id = context.Product?.Id;
                        var payload = new { name, exp, uid, aud, iss , iat, tenant_id, client_id, subscription_id, product_id };
                        var jwtPayloadBase64UrlEncoded = Convert.ToBase64String(Encoding.UTF8.GetBytes(JsonConvert.SerializeObject(payload))).Replace("/", "_").Replace("+", "-"). Replace("=", "");

                        // 3) Construct the Base64Url-encoded signature
                        using (RSA rsa = context.Deployment.Certificates["${JWT_CERTIFICATE_THUMBPRINT}"].GetRSAPrivateKey())
                        {
                        byte[] data2sign = Encoding.UTF8.GetBytes($"{jwtHeaderBase64UrlEncoded}.{jwtPayloadBase64UrlEncoded}");
                        var signature = rsa.SignData(data2sign, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
                        var jwtSignatureBase64UrlEncoded = Convert.ToBase64String(signature).Replace("/", "_").Replace("+", "-"). Replace("=", "");

                        // 4) Return the RS256-signed JWT as the value for the Authorization header
                        return $"Bearer {jwtHeaderBase64UrlEncoded}.{jwtPayloadBase64UrlEncoded}.{jwtSignatureBase64UrlEncoded}";
                        }

                        }"/>
                <cache-store-value key="@("data-vault-jwt-${KID}-${JWT_CERTIFICATE_THUMBPRINT}-" + context.Subscription?.Id + "-" + context.Product?.Id + "-" + context.Variables.GetValueOrDefault("tenantId", "${APP_TENANT_ID}"))" value="@((string)context.Variables["dataVaultJwt"])" duration="1200" caching-type="internal" />
            </when>
        </choose>
        <set-header name="X-Client-Ip" exists-action="override">
            <value>@(context.Request.IpAddress)</value>
        </set-header>
        <set-header name="Authorization" exists-action="override">
        <value>@((string)context.Variables["dataVaultJwt"])</value>
        </set-header>
        <set-header name="X-Tenant-Id" exists-action="override">
            <value>@(context.Variables.GetValueOrDefault("tenantId", "${APP_TENANT_ID}"))</value>
        </set-header>
    </inbound>
    <backend>
        <forward-request timeout="15" />
    </backend>
    <outbound>
        <base />
    </outbound>
    <on-error>
        <base />
    </on-error>
</policies>
