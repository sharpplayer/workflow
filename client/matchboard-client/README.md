# MatchboardClient

This project was generated using [Angular CLI](https://github.com/angular/angular-cli) version 21.2.1.

## Development server

To start a local development server, run:

```bash
ng serve
```

Once the server is running, open your browser and navigate to `http://localhost:4200/`. The application will automatically reload whenever you modify any of the source files.

## Code scaffolding

Angular CLI includes powerful code scaffolding tools. To generate a new component, run:

```bash
ng generate component component-name
```

For a complete list of available schematics (such as `components`, `directives`, or `pipes`), run:

```bash
ng generate --help
```

## Building

To build the project run:

```bash
ng build
```

This will compile your project and store the build artifacts in the `dist/` directory. By default, the production build optimizes your application for performance and speed.

## Running unit tests

To execute unit tests with the [Vitest](https://vitest.dev/) test runner, use the following command:

```bash
ng test
```

## Running end-to-end tests

For end-to-end (e2e) testing, run:

```bash
ng e2e
```

Angular CLI does not come with an end-to-end testing framework by default. You can choose one that suits your needs.

## Additional Resources

For more information on using the Angular CLI, including detailed command references, visit the [Angular CLI Overview and Command Reference](https://angular.dev/tools/cli) page.

## in VS code
Ctrl-Shift-P Dev Containers Run...

In the prompt:
npm start -- --host 0.0.0.0 --poll 2000

## Connecting from tablet
- Ensure server IP is reserved in router
- Make 443 and 8090 (for cert download) in going ports accessible on firewall (private only)
- cd C:\Matchboard\workflow
- .\scripts\init.ps1 -WebHost matchboard.local -WebIp <current-ip> -RenewWebCert
- Copy-Item C:\Matchboard\certs\web\matchboard-local-ca.pem C:\Matchboard\certs\web\matchboard-local-ca.crt
- cd C:\Matchboard\certs\web
- python -m http.server 8090
- On tablet  http://192.168.0.49:8090/matchboard-local-ca.crt
- In Android System settings, search CA Certificate and install downloaded cert
- Navigate to app and create PWA app on mobile.