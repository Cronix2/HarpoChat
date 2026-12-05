# Scanner de QR sans Google

**Date :** 2026-12-05.

**Décision du porteur du projet** : remplacer le scanner de Google par un décodage local (piste 1).

**Ne touche pas le serveur.**

## Pourquoi

- Le scan des invitations et des codes de sécurité passait par le scanner de Google (ML Kit, services Google Play), qui envoie des statistiques d'utilisation à Google. C'est contraire à la promesse de l'app : rien ne doit sortir du téléphone en dehors du mesh chiffré.
- Il ne marchait pas sur un téléphone sans services Google.

## Comment

- **Décodage** : ZXing *core*, déjà présent pour dessiner les QR. Seule la luminance de l'image sert ; un QR tourné ou en négatif est lu aussi (`QrDecoder`).
- **Caméra** : celle de l'app (CameraX, analyse d'image), dans un écran de scan commun à l'ajout de contact et à la vérification (`QrScanScreen`).
  - Chaque image est copiée le temps du décodage, puis effacée : aucune image n'est gardée.
  - Le premier QR lu referme l'écran.
- **Permission caméra** : la même que pour les photos et les vidéos, demandée au premier usage seulement.
- **Dépendance retirée** : `play-services-code-scanner`. L'APK ne déclare plus aucun composant Google Play.

## Conséquences

- La vérification d'un contact n'a plus de cas « scanner indisponible » : la comparaison des chiffres à l'œil reste possible, pour qui préfère.
- L'APK release passe de 42,6 à 42,35 Mo.

## Vérification

- **Tests JVM** (`QrDecoderTest`) : invitation, code de sécurité, QR tourné, petit QR dans une grande image, image sans QR, image unie. Les images simulent une caméra : fond bruité, lignes plus longues que l'image.
- **Émulateur** : l'écran de scan s'ouvre, demande la permission au premier usage et montre la caméra.
  - Un scan réel n'a pas pu être fait : la caméra de l'émulateur ne peut pas viser l'image placée dans sa scène virtuelle.
  - À refaire sur deux vrais téléphones : ajout d'un contact et vérification.
