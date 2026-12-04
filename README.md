# Distributed File Storage System

**Système de stockage et de réplication de fichiers distribué**

Un système de stockage distribué développé en Java permettant de stocker des fichiers sur plusieurs nœuds, de répliquer les blocs de données et d'améliorer leur disponibilité et leur intégrité.

---

## Présentation du projet

Ce projet consiste à concevoir et développer un système de stockage de fichiers distribué basé sur une architecture client-serveur.

Les fichiers sont découpés en blocs, puis répartis sur plusieurs nœuds de stockage. Chaque bloc peut être répliqué sur plusieurs nœuds afin de garantir sa disponibilité en cas de panne.

Le système intègre également un mécanisme de détection des pannes, une vérification d'intégrité avec SHA-256 et un mécanisme de réplication des blocs manquants.

## Objectifs

- Distribuer le stockage des fichiers sur plusieurs serveurs.
- Découper les fichiers en blocs.
- Assurer la réplication des blocs.
- Détecter les pannes des nœuds de stockage.
- Maintenir la disponibilité des données.
- Vérifier l'intégrité des blocs avec SHA-256.
- Permettre l'envoi, le téléchargement et la suppression des fichiers.
- Proposer une interface en ligne de commande et une interface graphique.

## Architecture du système

Le système repose sur trois composants principaux :

| Composant | Responsabilité |
|---|---|
| Client | Demande les opérations de stockage et de récupération |
| Metadata Server | Gère les métadonnées, les emplacements des blocs et l'état du cluster |
| Storage Nodes | Stockent physiquement les blocs et assurent leur réplication |

### Séparation des communications

Le système utilise deux mécanismes de communication :

- **Java RMI – Plan de contrôle :** permet au client et aux nœuds de communiquer avec le serveur de métadonnées pour gérer les opérations et les informations du cluster.
- **TCP – Plan de données :** permet de transférer directement les blocs entre le client et les nœuds de stockage.

Cette séparation évite de faire transiter le contenu des fichiers par le serveur de métadonnées.

## Technologies utilisées

- **Java 21** : développement de l'application.
- **Maven** : gestion des dépendances et construction du projet.
- **Java RMI** : communication distante et gestion des métadonnées.
- **TCP Sockets** : transfert des blocs de données.
- **SHA-256** : vérification de l'intégrité des blocs.
- **Java Swing** : développement de l'interface graphique.

## Organisation du projet

Le projet est organisé en cinq modules Maven :

```text
distributed-storage/
│
├── common/
│   └── Interfaces et structures partagées
│
├── metadata/
│   └── Serveur de métadonnées
│
├── storage/
│   └── Nœuds de stockage
│
├── client/
│   └── Client en ligne de commande
│
├── gui/
│   └── Interface graphique Swing
│
├── data/
│   └── Données locales des serveurs
│
├── pom.xml
└── README.md
```

## Fonctionnalités principales

### 1. Découpage des fichiers

Les fichiers sont divisés en blocs de taille configurable. Chaque bloc est identifié et stocké indépendamment.

### 2. Réplication

Chaque bloc peut être répliqué sur plusieurs nœuds distincts.

Exemple : avec un facteur de réplication de 3, chaque bloc possède trois copies sur trois nœuds différents.

### 3. Vérification de l'intégrité

Le système utilise SHA-256 pour vérifier que les blocs reçus correspondent aux blocs attendus.

### 4. Détection des pannes

Les nœuds envoient périodiquement des messages appelés *heartbeats* au serveur de métadonnées.

L'absence de heartbeat pendant le délai configuré permet de détecter un nœud indisponible.

### 5. Auto-guérison

Lorsqu'un nœud tombe en panne, le système identifie les blocs sous-répliqués et peut demander la création de nouvelles copies à partir des répliques disponibles.

### 6. Gestion des fichiers

Le système prend en charge :
- L'envoi de fichiers.
- Le téléchargement de fichiers.
- La création de répertoires.
- La suppression de fichiers et de répertoires.
- La consultation des informations des fichiers.
- Le partage et le retrait du partage.

### 7. Interfaces utilisateur

Deux interfaces sont disponibles :
- **CLI :** exécution des opérations avec des commandes textuelles.
- **GUI :** gestion du stockage à travers une interface graphique.

## Protocole de communication DFS1

Le transfert des blocs utilise un protocole applicatif personnalisé appelé **DFS1**, basé sur TCP.

Un message DFS1 contient les champs suivants :

| Champ | Description |
|---|---|
| MAGIC | Identifiant du protocole |
| OP | Type d'opération |
| BLOCK ID | Identifiant du bloc |
| SHA-256 | Empreinte du bloc |
| LONGUEUR | Taille des données |
| OCTETS | Contenu du bloc |

Les opérations disponibles sont :

| Opération | Description |
|---|---|
| PUT | Stocker un bloc |
| GET | Récupérer un bloc |
| DELETE | Supprimer un bloc |
| HAS | Vérifier la présence d'un bloc |

## Installation et exécution

### Prérequis

- Java JDK 21 ou version compatible.
- Apache Maven 3.10.2 ou version compatible.
- Windows, Linux ou macOS.

### 1. Cloner le projet

```bash
git clone <URL_DU_DEPOT>
cd distributed-storage
```

### 2. Compiler le projet

```bash
mvn clean install -DskipTests
```

Cette commande compile les modules et génère les fichiers JAR nécessaires.

### 3. Lancer le serveur de métadonnées

Dans un premier terminal :

```bash
java -jar metadata/target/metadata-server.jar
```

### 4. Lancer les nœuds de stockage

Ouvrir un terminal pour chaque nœud.

**Nœud 1 :**

```bash
java -jar storage/target/storage-node.jar --id node1 --port 5001 --data data/node1
```

**Nœud 2 :**

```bash
java -jar storage/target/storage-node.jar --id node2 --port 5002 --data data/node2
```

**Nœud 3 :**

```bash
java -jar storage/target/storage-node.jar --id node3 --port 5003 --data data/node3
```

**Nœud 4 :**

```bash
java -jar storage/target/storage-node.jar --id node4 --port 5004 --data data/node4
```

Chaque serveur doit être lancé dans un terminal séparé.

### 5. Lancer le client CLI

```bash
java -jar client/target/dfs-client.jar
```

### 6. Lancer l'interface graphique

```bash
java -jar gui/target/dfs-gui.jar
```

**Remarque :** le serveur de métadonnées et les nœuds de stockage doivent être démarrés avant le client ou l'interface graphique.

## Commandes disponibles

Une fois le client CLI démarré, les commandes suivantes sont disponibles :

| Commande | Description |
|---|---|
| `help` | Afficher l'aide |
| `ls [chemin]` | Lister les fichiers |
| `mkdir <chemin>` | Créer un répertoire |
| `put <local> <distant> [-r n]` | Envoyer un fichier |
| `get <distant> <local>` | Télécharger un fichier |
| `rm <chemin>` | Supprimer un fichier ou répertoire |
| `stat <chemin>` | Afficher les informations d'un fichier |
| `share <chemin> <user\|*>` | Partager un fichier |
| `unshare <chemin> <user>` | Retirer un partage |
| `status` | Afficher l'état du cluster |
| `exit` | Quitter le client |

## Tests réalisés

Les expérimentations effectuées permettent de vérifier plusieurs aspects du système :

- Envoi et téléchargement de fichiers.
- Découpage d'un fichier de 5 Mio en deux blocs avec une taille de bloc de 4 Mio.
- Réplication des blocs sur plusieurs nœuds.
- Vérification de l'intégrité avec SHA-256.
- Comparaison des empreintes du fichier original et du fichier récupéré.
- Détection de la panne d'un nœud.
- Récupération des données depuis une autre réplique.
- Réintégration d'un nœud après son redémarrage.
- Vérification de l'état de réplication du cluster.

## Limites et perspectives

Certaines améliorations peuvent être apportées au système :

- Ajouter un serveur de métadonnées secondaire pour améliorer la disponibilité.
- Sécuriser les communications avec TLS.
- Optimiser le transfert des blocs avec des flux pour réduire l'utilisation mémoire.
- Ajouter un mécanisme complet de rééquilibrage automatique de la charge.
- Améliorer la gestion des accès et des permissions.
- Étudier l'utilisation des codes d'effacement pour optimiser l'espace de stockage.

## Conclusion

Ce projet met en œuvre les principaux concepts des systèmes distribués : communication distante, stockage réparti, découpage en blocs, réplication, tolérance aux pannes et vérification de l'intégrité.

Il constitue une base pour comprendre et expérimenter la conception d'un système de stockage distribué avec Java, RMI et TCP.
