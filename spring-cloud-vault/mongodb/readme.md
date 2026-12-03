Proof of Concept: MongoDB Credentials Rotation
==============================================

This is a proof of concept showing how a proxied `MongoClient`
could integrate Vault's credential rotation for usage with Spring Data's `MongoDatabaseFactory` that exposes only parts of the client that are necessary for client interaction.

## Running the Example

* Simple integration: `MongoDbTests`
* Long-running test showing credential rotation: `MongoRotationIntegrationTests`

