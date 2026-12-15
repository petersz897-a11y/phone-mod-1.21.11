# Dumps the CraftPhone database to a timestamped file. Run from the deployment folder while compose is up.
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
docker compose exec -T db pg_dump -U craftphone -d craftphone --format=custom > "craftphone-$stamp.dump"
Write-Output "Wrote craftphone-$stamp.dump (store it encrypted; it contains private messages)."
