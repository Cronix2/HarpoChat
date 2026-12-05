# Vérification d'un contact après coup

**Date :** 2026-12-05.

**Décision du porteur du projet** : QR à scanner, avec les chiffres en secours (piste 1).

**Ne touche pas le serveur** : tout se passe sur le téléphone.

## But

- Un contact ajouté à distance reste « À vérifier ». Lors d'une rencontre en personne, on doit pouvoir confirmer qu'aucun intermédiaire ne s'est glissé dans l'ajout, puis marquer le contact vérifié.
- Le code de contrôle à 6 chiffres de l'ajout ne peut pas resservir : il est lié à la demande d'ajout, qui n'existe plus.

## Pistes étudiées

1. **QR, chiffres en secours (retenue)** : l'un scanne le QR de l'autre, le contact est marqué vérifié si les codes correspondent ; on peut aussi comparer les chiffres à l'œil. (Le scanner est local depuis la note `2026-12-05-scanner-local-design.md`.)
2. **Chiffres seuls** : 60 chiffres sont fastidieux à comparer ; un code plus court affaiblirait la protection.
3. **QR seul** : impossible sur un téléphone sans services Google.

## Code de sécurité

- **Entrées** : les deux clés d'identité Olm, gardées de chaque côté (`peers.peerIdentity` et le compte de l'appareil). Elles entrent déjà dans la racine de la conversation.
- **Même code des deux côtés, différent avec un intermédiaire** : celui-ci aurait donné sa propre clé à chacun.
- **Format** :
  - 60 chiffres, affichés en 12 groupes de 5 ;
  - 30 chiffres par clé, la plus petite clé d'abord, pour que l'ordre soit le même des deux côtés.
- **Empreinte d'une clé** :
  - SHA-512 de `"calc-safety-v1" ‖ clé`, puis 5 199 fois SHA-512 de `empreinte ‖ clé` ;
  - six blocs de 5 octets, chacun réduit modulo 100 000 en 5 chiffres.
- **Solidité** : chaque moitié ne dépend que d'une clé. Pour tromper la comparaison, un intermédiaire devrait fabriquer une clé dont l'empreinte de 30 chiffres (environ 100 bits) tombe juste ; l'itération rend chaque essai plus coûteux.
- **QR** : les 60 chiffres, sans espace ni rien qui désigne l'application.
  - Un QR d'invitation lu ici est refusé (« ce n'est pas un code de vérification »), et inversement.
- **Vecteur de référence** recalculé par une implémentation indépendante, figé dans les tests JVM : changer l'algorithme casserait la vérification entre deux versions.

## Écran « Vérifier le contact »

- **Accès** :
  - le bandeau orange « Contact non vérifié » de la conversation, devenu touchable ;
  - la fiche du contact (appui sur son nom), qui garde le renommage.
- **Contenu** : nom du contact, QR, 60 chiffres, explication en une ligne.
- **Actions** :
  - « Scanner son code » : scanner du système. Code identique : contact vérifié. Code différent : avertissement, rien n'est marqué.
  - « Les codes sont identiques » : pour la comparaison à l'œil, avec une confirmation dans la page.
  - Contact déjà vérifié : « Retirer la vérification ».
- **Vérification locale** : chacun scanne, ou compare, de son côté ; rien n'est envoyé au contact.
- **Anciens contacts appairés avant Olm** : pas de clé d'identité, donc pas de code. L'écran invite à refaire l'ajout.

## Vérification

- **Tests JVM** (`SafetyCodeTest`, 13 tests) : même code des deux côtés, format, intermédiaire détecté, un bit changé, une moitié par clé, lecture du QR, QR étranger refusé, verdicts du scan, vecteur de référence.
- **Test sur appareil** (`ThreadVerifyTest`) : marquer puis retirer la vérification.
- **Essai réel** (2026-12-05), app de debug et app release appairées à distance à travers le mesh :
  - les deux écrans affichent les mêmes 60 chiffres ;
  - « Les codes sont identiques » puis la confirmation marquent le contact vérifié : la conversation et la liste se mettent à jour ;
  - la fiche du contact ouvre l'écran, et « Retirer la vérification » remet le contact à vérifier ;
  - le scanner du système s'ouvre et se referme sans verrouiller l'app.
- **Reste à faire sur deux vrais téléphones** : un scan réel du QR (la caméra de l'émulateur ne peut pas viser l'écran d'un autre téléphone).
