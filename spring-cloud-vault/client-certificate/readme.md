Spring Cloud Vault Config Client Certificate Authentication
============================================================

This example uses Vault PKI as trust anchor for mutual TLS.

The server obtains its certificate from the `server` role, requires a client certificate (`server.ssl.client-auth=need`), and maps the certificate's common name to a user through Spring Security's X.509 support.

Clients obtain their certificate from the `client` role. The `orders-client`
policy allows issuing only certificates for `orders.client.local`, so each application can only obtain a certificate for its own identity.

## Running the Example

Run `ClientCertificateTests`. The tests use Vault within a Testcontainer so make sure to have a running Docker environment.
