# LoveAuth — заметки для Claude

- **Проверка лицензии (`premium/`) зависит от внутренностей Paper/netty и на других ядрах недоступна (2026-12-17, Soulshale).** `NmsHandles` ищет `Connection.setEncryptionKey(SecretKey)`,
  `ClientboundHelloPacket` и поле `channels`; на Soulshale сокет живёт в Rust, и настройка падала ERROR-ом со стеком, будто это наш баг. Теперь `isUnsupportedCore` (ReflectiveOperationException, LinkageError,
  «no bound listening channels») даёт одно предупреждение `log.premium-verify-unsupported` без стека, а проверка выключается; любая другая ошибка по-прежнему ERROR со стеком.
  Запасной вариант `setEncryptionKey(Cipher, Cipher)` сознательно НЕ добавлен: на таком ядре отсутствуют и остальные хуки (netty-каналы), метод в одиночку проверку не оживил бы. На живом Soulshale не проверено.
- Ветка по умолчанию — `master`.

- **Сброс пароля без потери аккаунта (владелец, 2026-12-18): `/loveauthadmin resetpassword <игрок>`.** Стирает хеш (`DatabaseManager#clearPassword`: `password_hash = NULL`, `password_enabled = 0`), гасит сессии и кикает игрока; привязка Discord и остальные настройки остаются.
  Игрок заходит через Discord (ветка `!hasPassword && hasDiscord` в `AuthManager`) и задаёт новый пароль в `/loveauth account` (смена подтверждается в Discord). **Без привязанного Discord команда отказывает:** `register()` отвергает уже существующую строку,
  то есть аккаунт без пароля и без Discord остался бы вообще без входа, а выдать себя за владельца по нику нельзя отличить; для такого случая остаётся `delete`. Не проверено на живом сервере с настоящим Discord-ботом.
- **Редирект старой команды `/ladmin` убран (владелец, 2026-12-18)**: сообщение «команда переехала» и сама регистрация `ladmin` удалены. Старый алиас теперь просто неизвестная команда.
