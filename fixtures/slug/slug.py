def slug(value: str) -> str:
    """Normalize a label into a lowercase, hyphen-separated slug."""
    return "-".join(value.lower().split(" "))
