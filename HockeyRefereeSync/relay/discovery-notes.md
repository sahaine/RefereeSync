# Automatic online discovery (pilot)
The same random 128-bit nearby match identifier is used for local advertising
and the relay room. The referee must still compare the end-to-end linking code.
Location is only requested during Start match / Find nearby matches. It is
rounded to about 11 metres and sent over HTTPS; discovery entries expire after
two minutes. The response contains only anonymous room identifiers, not coordinates.
No background location permission is requested. Local links are still available
if location or internet is unavailable. Match metadata expires after seven days;
the relay does not store match events.

The production Worker must be updated before releasing this app build.
