from django.db import migrations


def refresh_rows(apps, schema_editor):
    # Reuse the maintenance worker to refresh only previously indexed payment tables.
    document = apps.get_model("archive", "Document")
    document.objects.using(schema_editor.connection.alias).filter(
        collection_facts__isnull=False, collection_facts__due__isnull=True, extracted_text__icontains="importo",
    ).filter(extracted_text__icontains="entro").update(collection_facts=None)


class Migration(migrations.Migration):
    dependencies = [("archive", "0075_refresh_bill_rows")]
    operations = [migrations.RunPython(refresh_rows, migrations.RunPython.noop)]
