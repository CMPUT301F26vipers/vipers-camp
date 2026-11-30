# Vipers Camp

Vipers Camp is an Android app for booking popular campsites fairly. Owners list their campsites
and open a lottery for the nights they offer. Campers join the lottery's waiting list, the app
draws the winners at random when registration ends, and each winner picks the nights they want
to reserve. If a winner declines, the app draws a replacement from the people who weren't picked.

There's no login: each phone is one user, identified by its device ID.

## What it does

**Campers (entrants)**
- Search and filter campsites, see a campsite's details, photo and location on a map, or open
  one by scanning its QR code
- Join or leave a lottery's waiting list, and get notified when they win or aren't picked
- Reserve nights after winning, or decline the win
- See active and past reservations, cancel one, and download a reservation as a CSV file
- Message the owner about a reservation, and rate and review a campsite after a stay
- Edit their profile and photo, turn notifications off, or delete their profile

**Owners**
- Register campsites with details, a promo photo, a map location, nightly price, available
  nights, rules and a cancellation policy, and show a QR code for each one
- Create lotteries (one or more campsites) with registration and booking periods, a number of
  winners and a waiting list limit; the draw runs automatically, or straight away with Draw Now
- See who is on the waiting list and send them a notification
- See active, past and cancelled reservations, reject one, and message the camper

**Admins**
- Browse and remove campsites, profiles, images, ratings and reviews
- Review message and notification logs

## Team

| Name | CCID | GitHub |
|---|---|---|
| Maazin Osama Khattak (team lead) | maazinos | [Maazin2007](https://github.com/Maazin2007) |
| Huan Zhang | huan18 | [HuanZhang2006](https://github.com/HuanZhang2006) |
| Felix Yang | felix4 | [spectrian](https://github.com/spectrian) |
| Shail Shivabhai Chaudhari | shailshi | [Shail2597](https://github.com/Shail2597) |
| Angadveer Chahal | angadvee | [AngadChahal21](https://github.com/AngadChahal21) |
| Ihsan Muhammad Anjakkulam | anjakkul | [Ihsan-A14](https://github.com/Ihsan-A14) |

## Project layout

- `project/`: the Android Studio project (Kotlin, Jetpack Compose, Firebase Firestore)
- `doc/data-model.md`: the Firestore collections and the rules every story follows
- `doc/uml/`: the UML class diagrams (PlantUML)
- [Wiki](https://github.com/CMPUT301F26vipers/vipers-camp/wiki): backlog notes, UI mockups,
  storyboards, CRC cards, meeting minutes and weekly sprint records

## Building and testing

Open `project/` in Android Studio and run the `app` configuration (minimum Android 8.0, API 26).

```
cd project
./gradlew testDebugUnitTest          # unit tests
./gradlew connectedDebugAndroidTest  # intent tests, needs an emulator or phone
```

## References

- [Android developer docs](https://developer.android.com/docs) and the
  [Jetpack Compose docs](https://developer.android.com/develop/ui/compose/documentation)
- [Cloud Firestore for Android](https://firebase.google.com/docs/firestore)
- [WorkManager](https://developer.android.com/topic/libraries/architecture/workmanager), for the
  automatic draw and phone notifications
- [ZXing](https://github.com/zxing/zxing), to make campsite QR codes
- [Google code scanner](https://developers.google.com/ml-kit/vision/barcode-scanning/code-scanner),
  to scan them
- CMPUT 301 lab materials and lectures
