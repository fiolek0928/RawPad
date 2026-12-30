# 🎮 RawPad

**Pad po kablu → surowe USB → GeForce NOW na telefonie.**

RawPad to aplikacja na Androida, która sama odczytuje przewodowego pada Xbox przez USB Host API, z pominięciem systemowego sterownika kontrolera, i przekazuje go do GeForce NOW w pełnoekranowym `WebView` jako standardowy gamepad W3C.

## ✨ Funkcje

- Odczyt pada bezpośrednio przez `UsbManager`
- Obsługa protokołów Xbox One / Series (GIP) i Xbox 360 (XInput)
- Wirtualny gamepad W3C: 4 osie i 17 przycisków, analogowe spusty
- Martwa strefa gałek 0.08
- Pełny ekran, także w obszarze wycięcia na aparat
- Obraz gry rozciągnięty na cały wyświetlacz
- Ekran nie gaśnie podczas gry

## 📋 Wymagania

| Element | Wymaganie |
|---|---|
| Android | 8.0 (API 26) lub nowszy |
| Telefon | obsługa USB Host (OTG) |
| Pad | przewodowy Xbox One / Series lub Xbox 360 |
| Akcesoria | przejściówka USB OTG i kabel z obsługą danych |
| Konto | GeForce NOW |

Sprawdzony pad: **PDP 049-012** (Xbox One / Series). Obsługa Xbox 360 jest w kodzie, ale nie została sprawdzona na sprzęcie.

## 📥 Instalacja (bez Android Studio)

1. Wejdź w zakładkę **Releases** tego repozytorium.
2. W najnowszym wydaniu, w sekcji **Assets**, pobierz plik `.apk`.
3. Otwórz go na telefonie i w razie pytania zezwól na instalację z tego źródła.
4. Telefon może pokazać ostrzeżenie, bo aplikacja nie pochodzi ze sklepu. Instaluj tylko plik pobrany z tego repozytorium.
5. Podłącz pada przez OTG, otwórz RawPad i zezwól na dostęp do USB.

## 🚀 Budowanie ze źródeł

1. Otwórz projekt w Android Studio i zrób **Sync**.
2. Włącz w telefonie debugowanie USB i kliknij **Run**.
3. Odłącz telefon od komputera i podłącz pada przez OTG.
4. Zezwól na dostęp do urządzenia USB.
5. Zaloguj się do GeForce NOW i graj.

### Wersja Release

**Build → Generate Signed App Bundle / APK → APK → release**

Minifikacja i R8 są celowo wyłączone w `app/build.gradle.kts`.

## 🗂️ Najważniejsze pliki

| Plik | Rola |
|---|---|
| `MainActivity.kt` | USB, parsowanie ramek, mostek JavaScript, WebView |
| `AndroidManifest.xml` | uprawnienia i uruchamianie po podłączeniu pada |
| `res/xml/device_filter.xml` | rozpoznawane urządzenia USB |
| `res/layout/activity_main.xml` | pełnoekranowy WebView |

## ⚙️ Jak to działa

```
Pad ──USB──▶ UsbManager ──▶ parser GIP / XInput ──▶ mostek JS ──▶ navigator.getGamepads() ──▶ GeForce NOW
```

## 🛠️ Rozwiązywanie problemów

| Problem | Co sprawdzić |
|---|---|
| Brak napisu „Pad połączony” | włączone OTG, kabel, przejściówka |
| Pad nie działa po ponownym uruchomieniu | odłącz i podłącz kabel |
| Boczny pasek telefonu widoczny w grze | wyłącz go lub zwiększ przezroczystość w ustawieniach systemu |
| Release się zamyka | błąd `FATAL EXCEPTION` w Logcat |

Do testowania pada można tymczasowo ustawić `START_URL` na `https://hardwaretester.com/gamepad`.

## ⚠️ Ograniczenia

- Brak obsługi padów PlayStation, Switch i zwykłych HID
- Brak wibracji
- Tylko połączenie przewodowe
- Zmiany na stronie GeForce NOW mogą zepsuć działanie w `WebView`

## ℹ️ Informacja

Projekt nieoficjalny, niezwiązany z firmami NVIDIA ani Microsoft. Nazwy GeForce NOW i Xbox należą do ich właścicieli.
