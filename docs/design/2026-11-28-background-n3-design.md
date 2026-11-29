# Étape N3 : réception quand l'app est verrouillée

**Date :** 2026-11-28. **Décision du porteur du projet :** modèle « boîte de dépôt scellée ».

## Problème

Verrouiller l'app ferme la base chiffrée, efface sa clé de la mémoire et coupe le réseau. Pour recevoir des messages pendant ce temps, il faut garder un lien au mesh et pouvoir relever les boîtes aux lettres sans le code secret. Et cela sans affaiblir le verrouillage.

## Modèles considérés

| Modèle | Verdict |
|---|---|
| **Boîte de dépôt scellée** : seuls les secrets de relève sont lisibles sans le code ; le courrier est rangé tel quel, chiffré | **Retenu** |
| Session gardée ouverte : la clé de la base reste en mémoire tant que le service tourne | Écarté : le verrouillage ne protège plus rien quand le téléphone est dans la poche |
| Pas d'arrière-plan : réception seulement app ouverte | Écarté : pas de temps réel |

## Fonctionnement

1. **Réglage explicite** : Réglages, « Réception en arrière-plan ». Le réglage est désactivé par défaut. Sur Android 13 et plus, l'activer demande la permission de notification, présentée au nom de la façade (« Calculator »).
2. **À chaque changement**, la session déverrouillée écrit la liste des boîtes à relever dans la **boîte de dépôt** (`security/DropBox.kt`). C'est un fichier chiffré avec une clé Android Keystore propre, utilisable sans le code.
   - Il ne contient que les **secrets de lecture des boîtes**. Ils permettent de relever et d'acquitter le courrier, pas de le lire : les clés de chiffrement des conversations restent dans la base SQLCipher.
3. **App verrouillée**, un **service de premier plan** (`bg/ResultService.kt`, type `remoteMessaging`) :
   - ouvre un lien au mesh, à débit réduit : CoverRate de 0,1 trame/s, trafic montant de 0,1 paquet/s ;
   - s'abonne aux boîtes et les relève ;
   - range chaque blob reçu **tel quel**, toujours chiffré de bout en bout, dans la boîte de dépôt ;
   - affiche une notification neutre : « Calculator — Nouveau résultat disponible », sans aucun contenu, en visibilité privée.
4. **Au déverrouillage** :
   - le service coupe son lien et la session prend le relais ;
   - le courrier rangé est traité comme s'il venait d'arriver : déchiffrement, insertion, accusés de réception ;
   - puis il est supprimé, et la notification aussi.
5. **Le code d'effacement**, et « Tout effacer », arrêtent le service, désactivent le réglage et détruisent la boîte de dépôt ainsi que sa clé Keystore.

Notification permanente du service : canal « Calculs en cours », importance minimale et silencieuse. La notification de résultat utilise le canal « Résultats ».

## Ce que gagne un attaquant qui a le téléphone, app verrouillée

- **Sans extraire la clé Keystore** : rien. Les fichiers sont chiffrés.
- **En extrayant la clé**, ce qui demande un téléphone compromis :
  - il obtient les secrets de relève, donc peut relever ou supprimer des messages en attente ;
  - il ne peut pas les lire, ni écrire au nom du contact ;
  - il ne voit ni les conversations, ni les contacts, ni les noms.

## Limites connues

- **Redémarrage du téléphone** : le service ne revient qu'à la prochaine ouverture de l'app, pour ne pas demander la permission de démarrage automatique.
- **Mode Doze** : sur certains téléphones, la réception peut être retardée en veille profonde. Une exclusion de l'optimisation de batterie pourra être proposée.
- **Temps réel** : deux causes de PUSH perdus ont été trouvées avec l'équipe serveur.
  - **Côté serveur (écart E23)** : après une reconnexion, la réplique utilisait d'abord les SURB les plus anciens, qui menaient à un inbox mort. Elle utilise désormais les plus récents (serveur v0.2.0, déployé sur le Pi).
  - **Côté app** : en arrière-plan, la gateway n'émet qu'une trame toutes les 10 s en moyenne. Un loop revenait donc souvent après son échéance, et était pris pour une réponse inconnue. Le délai de grâce suit maintenant le débit descendant (18 s au premier plan, 90 s en arrière-plan).
  - Les abonnements durent 30 minutes et sont renouvelés toutes les 15 minutes.
  - Vérifié après les deux correctifs : app verrouillée, le PUSH arrive 1,7 s après l'envoi du contact.
- **Boîtes de groupe** : la boîte de dépôt les surveille aussi (format des surveillances v2 : boîte partagée et jeton d'abonné). Elles ne sont jamais acquittées. Au démarrage du lien d'arrière-plan, les abonnements partent à 0,1 paquet/s : avec 5 boîtes, il faut quelques minutes avant que le temps réel soit établi. Entre-temps, le courrier arrive par la relève.
- **Latence app verrouillée** : à travers 3 nœuds, le PUSH mettait environ 30 s.
  - **Cause** : tout ce qui descend vers le téléphone (PUSH, réponses, retours de loops) partage une file que la gateway vide à 0,1 trame/s. Les loops, la moitié des leurres, y ajoutaient environ 0,05 trame/s. L'attente moyenne d'une telle file vaut 1/(μ − λ) : environ 20 à 30 s. App ouverte (1 trame/s), le même FETCH revenait en 1,2 s.
  - **Correctif** (choix du porteur du projet) : app verrouillée, les leurres sont tous des drops, sans loop. Le débit montant et le débit descendant ne changent pas, ni le coût en données. La mesure du mesh par les loops reprend à l'ouverture de l'app.
  - **Mesuré ensuite** : 1,1 s, 1,4 s, 1,9 s et 9,1 s sur quatre envois.
  - Le courrier arrive aussi par la relève, à la connexion puis toutes les 15 minutes, si un PUSH se perd.

## Vérification (émulateur, mesh de 3 nœuds harpo, harpo2 et harpo3)

1. **Activation** : demande de permission « Allow Calculator to send you notifications? », puis service actif en premier plan, type `remoteMessaging`.
2. **App A verrouillée, lien d'arrière-plan** : 3 nœuds vus, SUBSCRIBE et FETCH sur les 2 répliques hors gateway. Le lien tient plusieurs minutes à 0,1 trame/s.
3. **Message de B à A pendant le verrouillage** :
   - relevé par le lien d'arrière-plan et rangé chiffré dans le dépôt (2 fichiers) ;
   - notification « Nouveau résultat disponible » au bout de 30 s.
4. **Déverrouillage de A** : message affiché (« Push test 4 »), dépôt vidé, notification retirée.
