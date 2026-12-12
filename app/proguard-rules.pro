# Release (R8): solo reglas propias imprescindibles.
# OkHttp, Kotlinx Coroutines, Compose y AndroidX WebKit traen sus consumer
# rules. La Activity la conserva AGP desde el manifest.

# El bridge JS publica por WebMessageListener; el nombre del objeto JS es
# una cadena (no un símbolo), sin reglas necesarias. Los nombres de clase
# de dominio pueden ofuscarse: ningún JSON de plataforma llega al dominio
# con nombres de campo de clase (el payload JS usa claves JSON), y los
# enums de dominio solo se usan por identidad en el mismo proceso.
