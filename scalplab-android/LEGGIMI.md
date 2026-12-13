# ScalpLab Android

App Android (WebView + servizio in primo piano) che esegue ScalpLab con il robot attivo anche in background.
La pagina dell'app e' `app/src/main/assets/index.html` (stesso file di ScalpLab.html).
L'APK viene compilato da GitHub Actions (`.github/workflows/scalplab-apk.yml`) a ogni push sul branch `scalplab-build`
e pubblicato come Release scaricabile dal telefono.
