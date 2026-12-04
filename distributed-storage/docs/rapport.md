---
title: "Système de stockage et de réplication de fichiers distribué"
subtitle: "Mini-projet Systèmes Répartis — Sujet 10 — Java RMI et Sockets TCP"
author: "Nada — Génie Logiciel 2, ISIM Monastir"
date: "Novembre 2026"
lang: fr-FR
---

# 1. Introduction et cahier des charges

Ce mini-projet réalise un **coffre-fort numérique distribué** : les fichiers sont découpés en blocs, répartis sur plusieurs serveurs de stockage et **répliqués** pour rester disponibles malgré la panne d'un serveur. Le sujet impose l'architecture suivante, que nous avons suivie à la lettre :

| Exigence du sujet | Réalisation |
|---|---|
| Serveur de métadonnées RMI gérant l'arborescence, l'emplacement des blocs et les droits d'accès | `MetadataServiceImpl` (interfaces `MetadataService` et `NodeRegistryService`) |
| Transfert des blocs entre client et serveurs de stockage par Sockets TCP | `TcpBlockServer` (nœud) et `BlockTransfer` (client), protocole binaire `DFS1` |
| Auto-guérison : réplication d'un bloc si un serveur devient inaccessible | `HeartbeatMonitor` + `ReplicationManager` + ordres `REPLICATE` exécutés par les nœuds |

Le principe directeur est la **séparation du plan de contrôle et du plan de données** : le serveur de métadonnées ne voit jamais le contenu des fichiers (il ne manipule que des identifiants, des tailles, des empreintes et des adresses), ce qui évite qu'il devienne un goulot d'étranglement ; les octets circulent directement entre le client et les nœuds de stockage.

# 2. Architecture

![Architecture globale : traits pointillés = RMI, traits bleus = TCP](diagrams/01-architecture.png){width=100%}

Le projet est organisé en quatre modules Maven plus la documentation :

| Module | Contenu | Rôle |
|---|---|---|
| `common` | interfaces RMI, `FileInfo`, `BlockInfo`, `NodeInfo`, `NodeCommand`, `Protocol`, `BlockTransfer`, `Checksums` | contrat partagé par tous les composants |
| `metadata` | `MetadataServer`, `MetadataServiceImpl`, `HeartbeatMonitor`, `ReplicationManager` | cerveau du système |
| `storage` | `StorageNode`, `BlockStore`, `TcpBlockServer` | stockage physique et service des blocs |
| `client` | `DfsCli`, `DfsClient`, `UploadManager`, `DownloadManager` | interface utilisateur en ligne de commande |
| `docs` | ce rapport, diagrammes UML (sources PlantUML + PNG) | documentation |

## 2.1 Modèle de données

Un **fichier** (`FileInfo`) est une liste ordonnée de **blocs** (`BlockInfo`). Chaque bloc a un identifiant unique (UUID), un rang, une taille, une empreinte **SHA-256** et la liste des nœuds (`NodeInfo`) qui en détiennent une réplique. Les blocs ont une taille fixe (4 Mio par défaut ; le dernier bloc est partiel). Un fichier porte aussi son propriétaire, son facteur de réplication et l'ensemble des utilisateurs autorisés en lecture.

Côté serveur, les emplacements de blocs (`blockId → ensemble de nœuds vivants`) sont une structure **volatile**, reconstruite à partir des *rapports de blocs* envoyés par les nœuds, tandis que l'arborescence (répertoires, fichiers, blocs, empreintes, droits) est **persistée** dans `namespace.ser` après chaque modification (écriture dans un fichier temporaire puis renommage atomique). Ce choix suit le modèle de HDFS : la vérité sur « qui détient quoi » est ce que les nœuds déclarent réellement détenir.

## 2.2 Diagramme de classes

![Diagramme de classes](diagrams/02-classes.png){width=100%}

# 3. Protocoles

## 3.1 Plan de contrôle : RMI

Deux interfaces distantes sont exposées par le même objet, publié sous le nom `MetadataService` dans le registre RMI (port 1099) :

* **`MetadataService`** (clients) : `mkdir`, `list`, `stat`, `createFile`, `commitFile`, `openFile`, `delete`, `share`, `unshare`, `getClusterStatus`.
* **`NodeRegistryService`** (nœuds) : `register` (avec le rapport de blocs), `heartbeat` (renvoie une liste d'ordres), `blockReceived`.

**Modèle « tirer » (pull) pour les ordres.** Le serveur n'appelle jamais les nœuds : il dépose des ordres (`REPLICATE`, `DELETE`) dans une file propre à chaque nœud, que le nœud récupère comme réponse à son prochain heartbeat. Conséquence : aucun rappel RMI, donc aucun problème de pare-feu ou de NAT côté nœud, et la détection de panne repose sur un seul mécanisme.

## 3.2 Plan de données : protocole TCP « DFS1 »

Une connexion TCP par opération. Toutes les valeurs numériques sont en gros-boutiste (`DataOutputStream`).

| Opération | Requête (après `int MAGIC=0x44465331`, `byte op`, `UTF blockId`) | Réponse |
|---|---|---|
| `PUT` (1) | `UTF sha256`, `long longueur`, octets | `byte statut` |
| `GET` (2) | — | `byte statut` puis, si OK : `long longueur`, octets |
| `DELETE` (3) | — | `byte statut` |
| `HAS` (4) | — | `byte statut` |

Statuts : `0` OK, `1` introuvable, `2` empreinte invalide, `3` erreur. Le nœud **vérifie le SHA-256 pendant l'écriture** et rejette tout bloc dont l'empreinte diffère ; l'identifiant de bloc est validé par expression régulière (`[A-Za-z0-9-]{1,64}`) pour interdire toute traversée de répertoire.

# 4. Scénarios

## 4.1 Envoi d'un fichier

![Séquence d'envoi](diagrams/03-sequence-upload.png){width=100%}

1. Le client demande `createFile` : le serveur découpe le fichier en blocs et choisit, pour chacun, `R` nœuds cibles (politique de placement : nœuds vivants avec assez de place, triés par taux de remplissage croissant, départage aléatoire ; l'espace est « réservé » pour que les blocs d'un même fichier se répartissent).
2. Le client envoie chaque bloc **en parallèle** (pool de threads) vers chacune de ses cibles. Chaque nœud écrit dans un fichier temporaire, vérifie l'empreinte, renomme atomiquement, puis **notifie le serveur (`blockReceived`) avant de répondre OK** : quand le client reçoit l'acquittement, le serveur connaît déjà la réplique.
3. `commitFile` : le serveur vérifie que chaque bloc a au moins une réplique et que les empreintes du client concordent avec celles déclarées par les nœuds, puis publie le fichier (`COMPLETE`). Un fichier non validé reste invisible. Si un bloc n'a pu être écrit nulle part, l'envoi est annulé et le fichier supprimé ; si un bloc n'a que `R-1` répliques, l'auto-guérison complète le reste.

## 4.2 Téléchargement

![Séquence de téléchargement](diagrams/04-sequence-download.png){width=75%}

Le client obtient pour chaque bloc la liste (mélangée, donc la charge est répartie) des répliques **vivantes**, lit les blocs en parallèle, vérifie taille et SHA-256, et **bascule sur la réplique suivante** en cas de panne réseau ou de corruption. Les blocs sont écrits à leur offset (`rang × taille de bloc`) dans un fichier `.part` renommé en fin de transfert : un téléchargement interrompu ne laisse jamais un fichier tronqué sous le nom final.

## 4.3 Panne d'un nœud et auto-guérison

![Séquence d'auto-guérison](diagrams/05-sequence-self-healing.png){width=100%}

* Chaque nœud envoie un heartbeat toutes les 3 s. `HeartbeatMonitor` déclare « en panne » tout nœud silencieux depuis plus de 10 s (paramétrable) et retire ses répliques de la table des blocs.
* `ReplicationManager.scan()` (à chaque période du moniteur) compare, pour chaque bloc, répliques vivantes + copies en cours au facteur voulu. Pour chaque manque, il choisit une **source** vivante et une **cible** non encore détentrice, et dépose un ordre `REPLICATE` ; le nœud cible copie le bloc via TCP (`GET`), vérifie taille et empreinte, le stocke et le déclare (`blockReceived`). Une copie sans confirmation au bout de 30 s est considérée comme échouée et re-planifiée.
* **Retour d'un nœud** : son heartbeat est refusé (`UNKNOWN_NODE`), il se ré-enregistre avec son rapport de blocs ; les blocs devenus **sur-répliqués** sont supprimés sur les nœuds les plus chargés. Les copies de fichiers supprimés pendant la panne sont purgées grâce à la liste `pendingDeletes`.
* Si **aucune** réplique vivante n'existe, le bloc est signalé comme perdu (`status`) : il redevient lisible si un nœud détenteur revient.

# 5. Choix de conception

| Décision | Justification |
|---|---|
| Blocs de taille fixe (4 Mio) | parallélisme des transferts, granularité de réplication fine, reprise simple |
| SHA-256 par bloc, vérifié par le nœud, le client et lors de la réplication | détection de corruption à tous les maillons |
| Écriture `.tmp` + renommage atomique | un bloc n'est jamais visible partiellement écrit, même en cas de crash |
| Le nœud notifie les métadonnées avant d'acquitter | le client ne croit jamais à une réplique que le serveur ignore |
| Rapport de blocs à l'enregistrement | le serveur peut redémarrer sans perdre la connaissance des emplacements |
| Verrou unique dans `MetadataServiceImpl` | opérations très courtes (aucune donnée de fichier) : cohérence simple et sûre plutôt que concurrence fine |
| Ordres transportés par les heartbeats | pas de rappels RMI, un seul canal à superviser |
| Droits : propriétaire + lecteurs (`share`/`unshare`, `*` = public) | seul le propriétaire écrit, supprime et partage |

**Concurrence.** Côté client, blocs transférés en parallèle (positions d'écriture disjointes via `FileChannel`). Côté serveur, toute lecture/écriture de l'état est sous `synchronized(lock)`. Côté nœud, `BlockStore` est thread-safe (fichiers distincts par bloc, compteur atomique).

# 6. Tests et résultats

Un **test de bout en bout** (`EndToEndHarness`, appelé par `EndToEndTest`) lance dans une seule JVM un serveur de métadonnées, trois nœuds de stockage (délai de panne 1,5 s) et deux clients, avec un fichier de 1 Mio + 123 octets en blocs de 64 Kio (17 blocs, dernier partiel). Il vérifie successivement :

1. envoi : 17 blocs × 2 répliques ; téléchargement octet pour octet identique ;
2. fichier vide ;
3. droits : `bob` refusé, autorisé après `share`, interdit de suppression, refusé à nouveau après `unshare` ;
4. **panne du nœud n1** : détection, re-réplication de ses 11 blocs sur les survivants, lecture intacte ;
5. **retour de n1** : retour à exactement 2 répliques par bloc ;
6. **réplique corrompue** (un octet modifié sur disque) : lecture correcte via une autre réplique (5 essais) ;
7. suppression : tous les blocs disparaissent des 3 nœuds.

Résultat : *« TOUS LES TESTS DE BOUT EN BOUT ONT RÉUSSI »*. Des tests unitaires de `BlockStore` (empreinte invalide, flux tronqué, traversée de répertoire, comptabilité d'espace) complètent l'ensemble.

**Démonstration avec les JAR réels** (`scripts/demo.sh`, 3 nœuds, fichier de 20 Mo = 5 blocs × 2 répliques) : envoi en 1,0 s, puis `kill -9 node2`. Extrait du journal du serveur :

```
20:58:02.277 WARN [metadata] PANNE détectée : nœud node2 (localhost:9002) – 3 réplique(s) perdue(s)
20:58:02.280 INFO [replication] Auto-guérison : bloc 68581fb8 (1/2 répliques) → copie node1 → node3
20:58:02.280 INFO [replication] Auto-guérison : bloc 710ff3da (1/2 répliques) → copie node3 → node1
20:58:02.280 INFO [replication] Auto-guérison : bloc f77cb5d5 (1/2 répliques) → copie node1 → node3
```

`status` indique ensuite 0 bloc sous-répliqué, 0 bloc perdu, et le fichier téléchargé est identique à l'original (`cmp`).

# 7. Guide d'utilisation

```bash
# Compilation (Maven)             # ou, sans Maven : scripts/build.sh  (JDK 17+)
mvn clean package
scripts/start-cluster.sh          # 1 serveur de métadonnées + 3 nœuds (ports 1099, 9001-9003)

java -jar dist/dfs-client.jar --user alice            # shell interactif
java -jar dist/dfs-client.jar --user alice mkdir /docs
java -jar dist/dfs-client.jar --user alice put rapport.pdf /docs/ -r 3
java -jar dist/dfs-client.jar --user alice ls /docs
java -jar dist/dfs-client.jar --user alice stat /docs/rapport.pdf
java -jar dist/dfs-client.jar --user alice share /docs/rapport.pdf bob
java -jar dist/dfs-client.jar --user bob get /docs/rapport.pdf copie.pdf
java -jar dist/dfs-client.jar --user alice status

scripts/kill-node.sh node2        # panne brutale → observer run/logs/metadata.log
scripts/restart-node.sh 2         # retour du nœud
scripts/demo.sh                   # scénario complet automatisé
```

Déploiement multi-machines : lancer le serveur avec `--host <son adresse>` (propriété `java.rmi.server.hostname`), chaque nœud avec `--host <son adresse> --meta <adresse serveur>:1099`, et ouvrir les ports 1099 et TCP des nœuds.

# 8. Limites et pistes d'amélioration

* **Serveur de métadonnées unique** (point de défaillance unique pour l'arborescence, comme le NameNode HDFS originel) : pistes — instantané répliqué, serveur de secours, ou consensus (Raft).
* **Authentification simulée** : l'identité est un nom d'utilisateur déclaré ; à renforcer (mot de passe haché, jetons signés) et à protéger par TLS sur RMI et TCP.
* **Blocs chargés en mémoire** lors des transferts (4 Mio par bloc et par thread) : acceptable ici, à remplacer par du streaming pour de très gros blocs.
* **Pas de rééquilibrage** automatique lors de l'ajout d'un nœud (seuls les nouveaux blocs en profitent) ni de contrôle d'intégrité périodique (*scrubbing*) des blocs au repos.
* **Blocs orphelins** si le fichier d'espace de noms est perdu : ils restent sur disque (par prudence, le serveur ne purge jamais ce qu'il ne connaît pas).
* Le sujet autorisait un client **CLI ou JavaFX** : nous avons choisi la CLI (shell interactif, barre de progression) ; `DfsClient` expose toute la logique et pourrait être réutilisé tel quel par une interface JavaFX.

# 9. Conclusion

Le système répond aux trois exigences du sujet : métadonnées centralisées en RMI, données transférées en TCP, et auto-guérison automatique après panne, démontrée par les tests et par la démonstration sur JAR réels. La séparation contrôle/données, la vérification d'intégrité à chaque étape et le modèle de rapports de blocs (le serveur reconstruit sa vision du cluster à partir des nœuds) en sont les points forts.
