# Deployment baseline

The GitLab shell runner connects to the approved Tomcat host as the application account with a dedicated SSH key. Set protected project variables `MLA_SSH_HOST`, `MLA_SSH_PORT`, masked `MLA_SSH_KEY_B64`, and the verified `MLA_SSH_KNOWN_HOSTS` file. Set `MLA_WEBAPPS_DIR` to the Tomcat Host appBase and `MLA_RELEASE_DIR` outside it. Tomcat auto-deploy maps `myla.war` to `/myla`. Enable the manual deploy job with the protected `MLA_DEPLOY_ENABLED=true` variable.

Set `MLA_SMOKE_URL` to the HTTPS health endpoint, `MLA_SMOKE_RESOLVE` to its curl host/port/address mapping, and `MLA_CA_CERT` to the file containing the trusted certificate. The smoke test requires the deployed health response to match the pipeline commit. For the synthetic preview only, set protected `MLA_BUILD_PROFILE=demo`.

The deploy job verifies the package digest and snapshots the current WAR before atomically replacing it. Manual rollback requires a previous WAR. Keep deployment disabled until PostgreSQL profile behavior and health, Runner placement, release permissions and a recovery rehearsal are verified.
