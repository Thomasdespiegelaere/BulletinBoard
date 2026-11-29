# BulletinBoard

## todo
- [x] personen lijst toevoegen
- [x] auto en interactive client
- [x] timestamp
- [x] group chat
- [x] meerdere server partities
- [ ] 2 tags en id's
- [ ] denial of service

## Onderzoek

### Mixed Network

Mix network maakt gebruik van proxy servers die berichten van meerdere zenders ontvangen 
en deze door elkaar shudden. Er wordt ook encapsulatie encryptie toegepast waarbij ieder bericht
wordt geincrypteerd met de publieke sleutel van de volgende proxy. Wanneer deze decrypted
kan hij het adres zien van de volgende proxy waar hij naar moet sturen. Elke node van het 
netwerk kent dus enkel de adressen van de vorige en volgende node. Ook kunnen er random berichten
worden toegevoegd om het nog moeilijker te maken. Ook kunnen er delays worden toegevoegd bijvoorbeeld
op basis van een treshold. De proxy zou in dat geval wachten tot hij bv. 100 berichten heeft 
ontvangen alvorens ze dan in random volgorde uit te sturen.

Bericht van A → B:

<code>K<sub>M</sub>{R1 || K<sub>AB</sub>{R0 || message || K<sub>M</sub>{S1 || A}, K<sub>x</sub>} || B}</code>

Antwoord van B → A:

<code>K<sub>M</sub>{S1 || A} || K<sub>x</sub>{S0 || response}</code>

Met: K<sub>M</sub> = de mix's publieke sleutel, R0/1 = random waardes
, A/B = adres A/B, S0/1 = random string en K<sub>x</sub> = one time sleutel.
In dit voorbeeld wordt er maar één mix gebruikt normaal zijn dit er meerdere aan elkaar geschakelt.

[wikipedia uitleg](https://en.wikipedia.org/wiki/Mix_network#How_it_works)

### Groupchat

Voor het implementeren van de groupchat hadden we enkele ideeën. Het eerste idee was om het
aantal mensen die in de groupchat zitten mee te geven aan de server een cell zou dan dit 
bevatten: <code>{m || idx || tag}<sub>AB</sub> || aantal}</code> Wanneer een gebruiker dan de id met
corresponderende tag zou opvragen, zal er één van het aantal worden afgetrokken. Wanneer
iedereen dan het bericht heeft opgehaald kan het bericht worden verwijderd. 
Dit heeft het probleem dat het de groep grootte lekt aan de server wat niet mag aangezien
de server nieuwsgierig is. 

Een tweede idee is om het aantal in de encrypted sectie te plaatsen.
Op deze manier kan de server er niet aan. Alleen heb je hier het probleem dat wanneer een andere
client dan het bericht opvraagt deze verwijderd wordt. Dan zou de client het bericht 
moeten decrypteren en vervolgens het bericht terugplaatsen op de server met het nieuwe aantal.
Dit zou niet werken omdat er hier meerdere problemen zijn. Het eerste probleem is dat
het onveilig zou zijn om het bericht weer met dezelfde tag en id op de server te plaatsen.
Dit zorgt er dan voor dat de andere clients niet meer weten waar ze het bericht kunnen ophalen
als de tag en id zijn veranderdt. Het tweede probleem doet zich voor als de client die
de message heeft opgevraagd crashed. Dit zorgt ervoor dat iedereen die message niet meer kan lezen.


Wat volgens ons het best is in beveilegings opzicht is dat de zender van het groepsbericht
dit bericht stuurt naar iedereen. Dit gebeurt dan via een apart kanaal van zender naar iedere 
afzonderlijke ontvanger. Aangezien je rechtstreeks stuurt naar iedere gebruiker moet je dan wel nog 
in de encrypted message een groep id plaatsen zodat je weet in welke groep het bericht geplaatst moet worden.
Dit is het veiligst en lekt niets van extra data naar de server. Maar dit zorgt natuurlijk wel voor minder 
efficientie aangezien er N berichten moeten geplaatst worden op het bulletinboard voor N users in de groep. 
Zolang de groepen dus relatief klein blijven is dit niet zo'n groot probleem.
Wanneer er grotere groepen zouden bestaan kan dit wel aanzienlijk performantie verlies op leveren.

### Redundancy

## Docker setup

``docker compose up --build``

In another terminal, you can watch traffic being distributed across all 3 partitions:

``docker compose logs -f server-1 server-2 server-3``

Or launch an interactive client connected to all 3 partitions through the mix network:

``docker compose run --rm manual-client``

## ideeën
- Twee id's en tags doorsturen per bericht om zo een gedropped bericht
  op te vangen zodat je het volgende kan opvragen
- Groeps chat door mee te sturen in het bericht hoeveel mensen het
  moeten opvragen en dan pas het bericht deleten wanneer de counter
  op nul staat (werkt niet server is nieuwsgierig)