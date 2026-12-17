# LoveAuth — заметки для Claude

- **Проверка лицензии (`premium/`) зависит от внутренностей Paper/netty и на других ядрах недоступна (2026-12-17, Soulshale).** `NmsHandles` ищет `Connection.setEncryptionKey(SecretKey)`,
  `ClientboundHelloPacket` и поле `channels`; на Soulshale сокет живёт в Rust, и настройка падала ERROR-ом со стеком, будто это наш баг. Теперь `isUnsupportedCore` (ReflectiveOperationException, LinkageError,
  «no bound listening channels») даёт одно предупреждение `log.premium-verify-unsupported` без стека, а проверка выключается; любая другая ошибка по-прежнему ERROR со стеком.
  Запасной вариант `setEncryptionKey(Cipher, Cipher)` сознательно НЕ добавлен: на таком ядре отсутствуют и остальные хуки (netty-каналы), метод в одиночку проверку не оживил бы. На живом Soulshale не проверено.
- Ветка по умолчанию — `master`.
