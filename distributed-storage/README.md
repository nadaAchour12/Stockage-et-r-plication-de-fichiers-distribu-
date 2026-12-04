# distributed-storage — Stockage et réplication de fichiers distribué (Sujet 10)

Java RMI (métadonnées, contrôle) + Sockets TCP (blocs de données) + auto-guérison par réplication.

```
distributed-storage/
├── pom.xml            parent Maven (modules common, metadata, storage, client)
├── common/            interfaces RMI, modèles (FileInfo, BlockInfo, NodeInfo…), protocole TCP
├── metadata/          MetadataServer, MetadataServiceImpl, HeartbeatMonitor, ReplicationManager
├── storage/           StorageNode, BlockStore, TcpBlockServer
├── client/            DfsCli (CLI), DfsClient, UploadManager, DownloadManager
├── scripts/           build.sh (sans Maven), start/stop-cluster.sh, kill/restart-node.sh, demo.sh
└── docs/              rapport (.md/.docx/.pdf) et diagrammes UML (.puml + .png)
```

## Prérequis
JDK 17+ (Maven 3.8+ optionnel). Linux/macOS/WSL pour les scripts `.sh` (sous Windows, lancer les `java -jar …` à la main).

## Compilation
```bash
mvn clean package            # JAR : metadata/target/metadata-server.jar, storage/target/storage-node.jar, client/target/dfs-client.jar
# ou, sans Maven :
scripts/build.sh             # JAR dans ./dist
```
(`start-cluster.sh` et `demo.sh` utilisent ./dist ; avec Maven, copier les 3 JAR dans ./dist.)

## Lancement manuel
```bash
java -jar dist/metadata-server.jar --port 1099 --data run/metadata --replication 2
java -jar dist/storage-node.jar --id node1 --port 9001 --data run/data/node1 --meta localhost:1099
java -jar dist/storage-node.jar --id node2 --port 9002 --data run/data/node2 --meta localhost:1099
java -jar dist/storage-node.jar --id node3 --port 9003 --data run/data/node3 --meta localhost:1099
java -jar dist/dfs-client.jar --user alice            # shell interactif (help)
```

## Démo automatisée
```bash
scripts/start-cluster.sh && scripts/demo.sh && scripts/stop-cluster.sh
```

## Tests
`mvn test` — `BlockStoreTest` (storage) et `EndToEndTest` (client : cluster complet dans la JVM, panne/retour d'un nœud, corruption, droits).
Lancement direct sans JUnit : classe `dfs.client.EndToEndHarness` (méthode `main`).

Voir `docs/rapport.docx` pour l'architecture, les protocoles et les choix de conception.
