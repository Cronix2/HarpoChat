# Finitions : lecture, inactivité, arrière-plan, vérification allégée

**Date :** 2026-12-06.

**Décisions du porteur du projet** (2026-12-05) :
- accusés de lecture en option, désactivés par défaut ;
- effacement après inactivité en option, avec un délai au choix ;
- relance au démarrage du téléphone, exclusion de l'économie de batterie ;
- APK arm64 en plus.

Le transfert du rôle d'administrateur a sa propre note (`2026-12-06-transfert-admin-design.md`).

**Serveur** : aucun format ne change. La vérification allégée s'appuie sur la v0.5.0 publiée par l'équipe serveur (E28).

## Accusés de lecture

- **Réglage** « Accusés de lecture », désactivé par défaut, rangé dans la base chiffrée.
- **Réciproque** : je n'envoie les miens que si je l'ai choisi, et je ne vois « lu » chez les autres que dans ce cas. Un accusé de lecture renseigne aussi sur l'activité de celui qui lit.
- **Message `Read`** (type 17) : jusqu'à 50 identifiants. Il part quand une conversation privée est affichée, pour les messages reçus pas encore lus. Jamais dans un groupe, ni vers un ancien contact.

## Effacement après une longue inactivité

- **Réglage** : désactivé, 7, 30 ou 90 jours sans ouvrir l'espace privé. Le décompte repart à chaque déverrouillage.
- **Stockage** : le délai et la date du dernier déverrouillage, arrondie au jour, sont dans des préférences privées, hors de la base. Ils doivent rester lisibles app verrouillée.
- **Contrôle** :
  - au lancement de l'app, avant la calculatrice ;
  - par une tâche `JobScheduler` quotidienne, gardée après redémarrage.
  - Pas au démarrage du téléphone : l'horloge n'y est pas toujours synchronisée, et une date fausse pourrait déclencher un effacement à tort.
- **Effacement** : le même que le code d'effacement, silencieux. L'app se présente ensuite comme neuve.
- **Effacement complet** : il supprime désormais toutes les bases et tous les fichiers de préférences, plus seulement les nôtres.
  - L'essai réel a montré que l'ancien scanner de Google avait laissé un identifiant d'installation stable et une base d'événements, qui survivaient à l'effacement.
  - L'app les retire aussi au démarrage, sur les téléphones mis à jour.

## Réception app verrouillée

- **Démarrage du téléphone** : la réception en arrière-plan repart seule si elle est activée (`BOOT_COMPLETED`, permission normale).
- **Transfert d'administrateur, limite** : la génération du nouvel administrateur arrivée avant le transfert signé est mise de côté en mémoire. Si l'app se verrouille entre les deux, ce membre attendra la génération suivante.
- **Économie de batterie** : la ligne « Réception plus fiable » demande l'exclusion du mode Doze, et affiche l'état actuel.
- **Temps réel après verrouillage** (diagnostic de l'équipe serveur) :
  - le lien d'arrière-plan garde le débit de premier plan pendant 45 s, le temps du rattrapage et des abonnements, puis passe à 0,1 trame/s ;
  - app verrouillée, il ne redemande plus l'annuaire : rien ne doit revenir par la file descendante, à part les PUSH ;
  - côté serveur, la v0.5.1 applique aussitôt un changement de débit.
- **Messages qui pouvaient se perdre** (audit après la vidéo jamais arrivée) :
  - la session ne vidait la boîte de dépôt qu'une fois au déverrouillage ; un blob rangé juste après par le service, qui s'arrête à ce moment-là, attendait le déverrouillage suivant. Elle la revide désormais à chaque blob rangé ;
  - une session Olm introuvable faisait acquitter puis oublier le blob ; il reste maintenant sur le serveur, et reviendra.
  - La cause exacte de la vidéo perdue n'est pas prouvée : l'app release n'écrit aucun journal.

## Vérification allégée des envois (E28)

- Après le dépôt d'une pièce jointe, l'app relit seulement les en-têtes des morceaux (4 octets chacun) sur chaque réplique, au lieu de retélécharger tout le média. Seuls les morceaux manquants sont redéposés.
- **Relève** : 3 SURB dans un paquet Small, 64 en-têtes par réponse au plus. Elle reprend après le dernier en-tête tant que la réplique annonce une suite.
- **Repli** : un nœud antérieur à v0.5.0 ne répond pas. Après 20 s, l'app revient à la relève complète.
- **Essai réel** sur le mesh du Pi : une vidéo de 0,9 Mo (33 morceaux), soit 66 dépôts et 2 relèves d'en-têtes, sans aucune relève complète.

## Livraison

- Chaque release publie aussi un APK limité aux téléphones 64 bits (`-Pabi=arm64`), de 19,9 Mo au lieu de 42,4 Mo.
- La procédure de signature est dans `docs/SIGNING.md`.

## Vérification

- **JVM** : `ReadMessageTest`, `InactivityTest`, `GoogleTracesTest`, `NetLogicTest` (débit après verrouillage), `ActionErrorTest`, et les tests de groupe.
- **Sur appareil** : `ReadReceiptsTest`, `InactivityOnDeviceTest`, `DropBoxSignalTest`, `AttachmentPostOnDeviceTest` (en-têtes, morceaux manquants seuls), `Migration910Test`.
- **Essais réels**, entre l'app de debug et l'app release à travers le mesh :
  - « lu » affiché chez l'expéditeur ;
  - transfert d'administrateur, puis renommage du groupe par le nouvel administrateur ;
  - vérification allégée ;
  - exclusion de la batterie accordée ;
  - service relancé après un redémarrage de l'émulateur ;
  - effacement au lancement après 8 jours d'inactivité simulés.
- **Incident pendant les tests** : un test sur appareil programmait la vraie tâche quotidienne avec une date de référence ancienne. Elle a tourné et effacé l'app de debug. Le test utilise maintenant la date du jour.
